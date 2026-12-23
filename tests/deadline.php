<?php
declare(strict_types=1);

use Stapleport\Store;

if (PHP_SAPI !== 'cli') exit;
require __DIR__.'/lib/bootstrap.php';

foreach ([true,false] as $test) {
    $db = tempnam(__DIR__, 'deadline');
    $store = new Store($db, '0x'.str_repeat('1',40), $test);
    foreach (['pending','confirming',$test?'simulated':'paid','outage'] as $state) {
        $order = $store->order(['transactionId'=>$state,'currency'=>'USD','total'=>'1.00','deadline'=>time()-1], null);
        file_put_contents(__DIR__.'/lib/state',$state);
        if ($state === 'outage') {
            try {
                $store->status($order);
                throw new LogicException('Unexpected success');
            } catch (RuntimeException $e) {
                if ($e->getMessage() !== 'Provider unavailable') throw $e;
            }
            file_put_contents(__DIR__.'/lib/state','pending');
        }
        $expected = $state === 'pending' ? 'expired' : 'review';
        if ($store->status($order) !== $expected || $store->view($order['key']) !== ['state'=>$expected,'test'=>$test]) {
            throw new LogicException('Unsafe expired order');
        }
    }
}
echo "8 deadline cases passed\n";
