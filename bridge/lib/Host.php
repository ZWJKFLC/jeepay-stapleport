<?php
declare(strict_types=1);

namespace Stapleport;

use RuntimeException;

final class Host
{
    public static function open(array $order): bool
    {
        $t = $order['terms'];
        $i = $order['invoice'];
        $fields = [$t['transactionId'],$i['id'],$t['merchant'],$t['app'],$t['currency'],
            ltrim(str_replace('.', '', $t['total']), '0'),(string)$t['deadline'],$i['chain'] === 78756?'test':'bsc'];
        foreach ($fields as $field) {
            if (!is_string($field) || $field === '' || preg_match('/[\x00-\x1F]/', $field)) return false;
        }
        $line = implode("\t", $fields)."\n";
        if (strlen($line) > 1024) return false;
        $socket = stream_socket_client('unix://'.dirname(__DIR__).'/stapleport-private/verify.sock', $errno, $error, 2);
        if (!$socket) throw new RuntimeException('Host unavailable');
        try {
            stream_set_timeout($socket, 2);
            if (fwrite($socket, $line) !== strlen($line)) throw new RuntimeException('Host unavailable');
            return match (fread($socket, 1)) {
                '1'=>true, '0'=>false, default=>throw new RuntimeException('Host unavailable')
            };
        } finally {
            fclose($socket);
        }
    }
}
