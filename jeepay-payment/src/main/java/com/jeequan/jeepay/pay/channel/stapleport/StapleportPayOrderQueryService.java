package com.jeequan.jeepay.pay.channel.stapleport;

import com.jeequan.jeepay.core.entity.PayOrder;
import com.jeequan.jeepay.pay.channel.IPayOrderQueryService;
import com.jeequan.jeepay.pay.model.MchAppConfigContext;
import com.jeequan.jeepay.pay.rqrs.msg.ChannelRetMsg;
import org.springframework.stereotype.Service;

@Service
public class StapleportPayOrderQueryService implements IPayOrderQueryService {
    private final LocalCheckout checkout;

    public StapleportPayOrderQueryService(LocalCheckout checkout) {
        this.checkout = checkout;
    }

    public String getIfCode() {
        return LocalCheckout.CODE;
    }

    public ChannelRetMsg query(PayOrder order, MchAppConfigContext context) throws Exception {
        if (!Byte.valueOf(PayOrder.STATE_ING).equals(order.getState())) return ChannelRetMsg.unknown();
        var data = checkout.run(order, context, false);
        String state = data.getString("state");
        if (!checkout.test && "paid".equals(state)) return ChannelRetMsg.confirmSuccess(order.getChannelOrderNo());
        if ("pending".equals(state) || "confirming".equals(state) || (checkout.test && "simulated".equals(state))) {
            return ChannelRetMsg.waiting();
        }
        return ChannelRetMsg.unknown();
    }
}
