<?php
declare(strict_types=1);

use Stapleport\Store;

if (PHP_SAPI !== 'cli') exit;
require __DIR__.'/lib/bootstrap.php';

try {
    $input = json_decode(stream_get_contents(STDIN, 4096), true, 8, JSON_THROW_ON_ERROR);
    [$origin,$file,$test] = Store::settings();
    $action = $input['action'];
    $id = $input['id'];
    $deadline = $input['deadline'];
    $currency = $input['currency'];
    $cents = $input['cents'];
    $ref = $input['ref'] ?? null;
    if (!in_array($action, ['create','query'], true) ||
        !in_array($currency, ['CNY','EUR','USD'], true) ||
        !is_int($cents) || $cents < 1 || $cents > 9999999999 ||
        !is_int($deadline) || $deadline <= time() ||
        !preg_match('/^[A-Za-z0-9_-]{1,64}$/D', $id) ||
        ($action === 'query' ? !is_string($ref) || $ref === '' : $ref !== null) ||
        $input['mode'] !== ($test ? 'test' : 'bsc')) {
        throw new RuntimeException();
    }
    $terms = [
        'transactionId'=>$id,'merchant'=>$input['merchant'],'app'=>$input['app'],
        'currency'=>$currency,'total'=>intdiv($cents,100).'.'.sprintf('%02d',$cents%100),
        'deadline'=>$deadline
    ];
    $store = new Store($file, $input['treasury'] ?? '', $test);
    $order = $store->order($terms, $ref);
    $invoice = $order['invoice'];
    $reply = ['id'=>$id,'ref'=>$invoice['id'],'chain'=>$invoice['chain']];
    if ($action === 'create') {
        if ($order['state'] !== 'pending' || min($deadline,$invoice['expires']) <= time()) {
            throw new RuntimeException();
        }
        $reply['url'] = $origin.'/stapleport/checkout/'.$order['key'].'/';
    } else {
        $reply['state'] = $store->status($order);
    }
    echo json_encode($reply, JSON_THROW_ON_ERROR);
} catch (Throwable) {
    exit(1);
}
