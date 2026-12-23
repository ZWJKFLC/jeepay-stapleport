<?php
declare(strict_types=1);

namespace Stapleport;

final class Collect
{
    public int $chain;

    public function __construct(bool $test)
    {
        $this->chain = $test ? 78756 : 56;
    }

    public static function valid_treasury(string $address): bool
    {
        return preg_match('/^0x[0-9a-f]{40}$/D', $address) === 1;
    }

    public function create(string $treasury, string $channel, string $amount): array
    {
        return compact('treasury','amount') + ['id'=>$channel,'wallet'=>'0x'.str_repeat('a',40),'chain'=>$this->chain,'expires'=>time()+600];
    }

    public function check(array $invoice, ?callable $observed = null): string
    {
        $state = file_get_contents(__DIR__.'/state');
        if ($state === 'outage') {
            $observed();
            throw new \RuntimeException('Provider unavailable');
        }
        return $state;
    }
}
