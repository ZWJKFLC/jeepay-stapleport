<?php
declare(strict_types=1);

namespace Stapleport;

use PDO;
use RuntimeException;

final class Store
{
    private PDO $db;
    private Collect $collect;

    private const DIR = __DIR__.'/../stapleport-private/';

    public static function settings(): array
    {
        $cfg = require self::DIR.'settings.php';
        $test = ($cfg['mode'] ?? '') === 'test';
        $origin = $cfg['origin'] ?? '';
        if ((!$test && ($cfg['mode'] ?? '') !== 'bsc')
            || (!preg_match('~^https://[a-zA-Z0-9.-]+(:[0-9]{1,5})?$~D', $origin)
                && !($test && preg_match('~^http://127\.0\.0\.1:[0-9]{1,5}$~D', $origin)))) {
            throw new RuntimeException('Invalid site settings');
        }
        $other = self::DIR.($test ? 'bsc' : 'test').'.sqlite';
        if (is_file($other)) {
            $db = self::connect($other);
            if ($db->query("SELECT 1 FROM sqlite_master WHERE type='table' AND name='sp_orders'")->fetchColumn()
                && $db->query("SELECT 1 FROM sp_orders WHERE state IN ('pending','confirming') LIMIT 1")->fetchColumn()) {
                throw new RuntimeException('Restore previous mode and reconcile outstanding orders');
            }
        }
        return [$origin, self::DIR.$cfg['mode'].'.sqlite', $test];
    }

    private static function connect(string $path): PDO
    {
        if (!is_file($path)) throw new RuntimeException('Missing database');
        $db = new PDO('sqlite:'.$path, null, null, [PDO::ATTR_ERRMODE=>PDO::ERRMODE_EXCEPTION]);
        $db->exec('PRAGMA busy_timeout=5000');
        return $db;
    }

    public static function resume(string $key): self
    {
        [, $file, $test] = self::settings();
        $q = self::connect($file)->prepare('SELECT payload FROM sp_orders WHERE secret=?');
        $q->execute([$key]);
        $json = $q->fetchColumn();
        if (!$json) throw new RuntimeException('Unknown checkout');
        return new self($file, json_decode($json, true, 32, JSON_THROW_ON_ERROR)['invoice']['treasury'], $test);
    }

    public function transaction(string $no): ?array
    {
        return $this->lookup('txn', $no);
    }

    public function __construct(string $database, private string $treasury, private bool $test)
    {
        if (!str_starts_with($database, '/') || !is_file($database)) {
            throw new RuntimeException('Pre-create a private SQLite file');
        }
        $this->db = self::connect($database);
        $this->db->exec('CREATE TABLE IF NOT EXISTS sp_orders (
            txn TEXT PRIMARY KEY NOT NULL, secret TEXT UNIQUE NOT NULL, ref TEXT UNIQUE NOT NULL,
            payload TEXT NOT NULL, state TEXT NOT NULL, checked INTEGER NOT NULL DEFAULT 0)');
        $this->collect = new Collect($test);
    }

    private function lookup(string $field, string $value): ?array
    {
        $query = $this->db->prepare("SELECT * FROM sp_orders WHERE $field=?");
        $query->execute([$value]);
        $row = $query->fetch(PDO::FETCH_ASSOC);
        if (!$row) {
            return null;
        }
        $data = json_decode($row['payload'], true, 32, JSON_THROW_ON_ERROR);
        $i = $data['invoice'];
        if ($i['chain'] !== $this->collect->chain || !Collect::valid_treasury($i['treasury'])
            || $i['amount'] !== $data['quote']['amount']
            || ($this->test && $row['state'] === 'paid')
            || $i['id'] !== $row['ref'] || $data['terms']['transactionId'] !== $row['txn']) {
            throw new RuntimeException('Order configuration changed');
        }
        return $data + ['state'=>$row['state'], 'key'=>$row['secret'], 'checked'=>(int)$row['checked']];
    }

    public function order(array $terms, ?string $ref): array
    {
        $txn = $terms['transactionId'];
        $order = $this->lookup('txn', $txn);
        if ($order !== null) {
            if ($order['terms'] !== $terms || ($ref !== null && $order['invoice']['id'] !== $ref)) {
                throw new RuntimeException('Order mismatch');
            }
            return $order;
        }
        if ($ref !== null) {
            throw new RuntimeException('Unknown order');
        }
        if (!Collect::valid_treasury($this->treasury)) throw new RuntimeException('Invalid treasury');
        $quote = Quote::fetch($terms['currency'], $terms['total']);
        $invoice = $this->collect->create($this->treasury, bin2hex(random_bytes(16)), $quote['amount']);
        $key = bin2hex(random_bytes(24));
        $payload = json_encode(compact('terms','quote','invoice'), JSON_THROW_ON_ERROR);
        $insert = $this->db->prepare("INSERT INTO sp_orders(txn,secret,ref,payload,state) VALUES (?,?,?,?,'pending')");
        $insert->execute([$txn,$key,$invoice['id'],$payload]);
        return $this->lookup('txn', $txn);
    }

    public function status(array $order): string
    {
        if (!in_array($order['state'], ['pending','confirming'], true)) {
            return $order['state'];
        }
        $deadline = min($order['terms']['deadline'], $order['invoice']['expires']);
        $observed = function () use ($order): void {
            $this->db->prepare("UPDATE sp_orders SET state='confirming' WHERE secret=? AND state='pending'")
                ->execute([$order['key']]);
        };
        $state = $this->collect->check($order['invoice'], $observed);
        $now = time();
        if (!in_array($state, ['pending','confirming','expired','review',$this->test?'simulated':'paid'], true)) {
            throw new RuntimeException('Inconsistent state');
        }
        if ($now >= $deadline) {
            $state = in_array($state, ['pending','expired'], true) ? 'expired' : 'review';
        }
        $update = $this->db->prepare("UPDATE sp_orders SET state=CASE
            WHEN state='confirming' AND ?='pending' THEN 'confirming'
            WHEN state='confirming' AND ?='expired' THEN 'review'
            ELSE ? END, checked=? WHERE secret=? AND state IN ('pending','confirming')");
        $update->execute([$state,$state,$state,$now,$order['key']]);
        return $this->lookup('secret', $order['key'])['state'];
    }

    public function view(string $key): array
    {
        $order = $this->lookup('secret', $key);
        if (!$order) {
            throw new RuntimeException('Unknown order');
        }
        $state = $this->status($order);
        if ($state === 'pending') {
            $open = Host::open($order);
            $state = $this->lookup('secret', $key)['state'];
            if ($state === 'pending' && !$open) $state = 'review';
            if ($state === 'pending' && time() >= min($order['terms']['deadline'], $order['invoice']['expires'])) {
                $state = 'expired';
            }
        }
        if ($state !== 'pending') {
            return ['state'=>$state === 'simulated'?'test_paid':$state,'test'=>$this->test];
        }
        $i = $order['invoice'];
        return [
            'invoice'=>['id'=>$i['id'],'amount'=>$i['amount'],'address'=>$i['wallet'],'chainId'=>$i['chain'],
                'expiresAt'=>min($order['terms']['deadline'],$i['expires'])*1000,'symbol'=>$this->test?'USDSP':'USDT',
                'token'=>$this->test?'0x0000000000000000000000000000000000000000':'0x55d398326f99059fF775485246999027B3197955'],
            'state'=>$state, 'rate'=>$order['quote']['label'],
        ];
    }
}
