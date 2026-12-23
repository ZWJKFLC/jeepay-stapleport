<?php
declare(strict_types=1);

use Stapleport\Store;

if (PHP_SAPI !== 'cli') exit;
require __DIR__.'/lib/bootstrap.php';

try {
    $view = Store::resume($argv[1])->view($argv[1]);
    if (isset($view['invoice']) !== ($view['state'] === 'pending')) exit(1);
    echo $view['state'];
} catch (Throwable) {
    echo 'unavailable';
}
