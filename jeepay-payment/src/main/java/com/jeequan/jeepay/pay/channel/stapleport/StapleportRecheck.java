package com.jeequan.jeepay.pay.channel.stapleport;

import com.jeequan.jeepay.core.entity.PayOrder;
import com.jeequan.jeepay.pay.service.ChannelOrderReissueService;
import com.jeequan.jeepay.service.impl.PayOrderService;
import java.util.Date;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

@Component
public final class StapleportRecheck implements InitializingBean, DisposableBean {
    private final LocalCheckout checkout;
    private final PayOrderService orders;
    private final ChannelOrderReissueService reissue;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "stapleport-recheck");
        thread.setDaemon(true);
        return thread;
    });
    private String cursor = "";

    public StapleportRecheck(LocalCheckout checkout, PayOrderService orders, ChannelOrderReissueService reissue) {
        this.checkout = checkout;
        this.orders = orders;
        this.reissue = reissue;
    }

    public void afterPropertiesSet() {
        if (!checkout.test) worker.scheduleWithFixedDelay(this::poll, 15, 12, TimeUnit.SECONDS);
    }

    private void poll() {
        try {
            Date now = new Date();
            var pending = orders.list(PayOrder.gw()
                .eq(PayOrder::getIfCode, LocalCheckout.CODE)
                .eq(PayOrder::getWayCode, LocalCheckout.WAY)
                .eq(PayOrder::getState, PayOrder.STATE_ING)
                .gt(PayOrder::getExpiredTime, now)
                .gt(PayOrder::getCreatedAt, new Date(now.getTime() - 600000))
                .gt(!cursor.isEmpty(), PayOrder::getPayOrderId, cursor)
                .orderByAsc(PayOrder::getPayOrderId).last("LIMIT 20"));
            for (PayOrder order : pending) {
                if (worker.isShutdown()) return;
                cursor = order.getPayOrderId();
                reissue.processPayOrder(order);
            }
            if (pending.size() < 20) cursor = "";
        } catch (Exception e) {
            LoggerFactory.getLogger(getClass()).warn("Stapleport query batch interrupted");
        }
    }

    public void destroy() {
        worker.shutdownNow();
    }
}
