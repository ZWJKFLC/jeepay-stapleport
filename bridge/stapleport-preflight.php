<?php
declare(strict_types=1);

use Stapleport\Host;
use Stapleport\Store;

if (PHP_SAPI !== 'cli') exit;
ini_set('display_errors', '0');
require __DIR__.'/lib/bootstrap.php';

try {
    if (PHP_INT_SIZE < 8 || !extension_loaded('curl') || !extension_loaded('pdo_sqlite')) {
        throw new RuntimeException();
    }
    [, $file, $test] = Store::settings();
    if (!is_file($file) || !is_readable($file) || !is_writable($file) || !is_writable(dirname($file))) {
        throw new RuntimeException();
    }
    $probe = [
        'terms'=>['transactionId'=>'P'.random_int(100000000,999999999).random_int(100000000,999999999), 'merchant'=>'probe', 'app'=>'probe',
            'currency'=>'USD','total'=>'0.01','deadline'=>time()+60],
        'invoice'=>['id'=>'probe','chain'=>$test?78756:56],
    ];
    if (Host::open($probe)) throw new RuntimeException();
    echo 'Stapleport 0.1.1 ', $test?'test':'bsc', " preflight OK\n";
} catch (Throwable) {
    fwrite(STDERR, "Preflight failed. Check PHP extensions, private directory, mode, open orders and host access.\n");
    exit(1);
}
