package com.jeequan.jeepay.pay.channel.stapleport;

import com.jeequan.jeepay.core.constants.CS;
import com.jeequan.jeepay.core.entity.PayOrder;
import com.jeequan.jeepay.pay.channel.AbstractPaymentService;
import com.jeequan.jeepay.pay.model.MchAppConfigContext;
import com.jeequan.jeepay.pay.rqrs.msg.ChannelRetMsg;
import com.jeequan.jeepay.pay.rqrs.payorder.UnifiedOrderRQ;
import com.jeequan.jeepay.pay.rqrs.payorder.UnifiedOrderRS;
import java.io.IOException;
import org.springframework.stereotype.Service;

@Service
public class StapleportPaymentService extends AbstractPaymentService {
    private final LocalCheckout checkout;

    public StapleportPaymentService(LocalCheckout checkout) {
        this.checkout = checkout;
    }

    public String getIfCode() {
        return LocalCheckout.CODE;
    }

    public boolean isSupport(String wayCode) {
        return LocalCheckout.WAY.equals(wayCode);
    }

    public String preCheck(UnifiedOrderRQ request, PayOrder order) {
        if (order.getExpiredTime() != null) order.setExpiredTime(new java.util.Date(order.getExpiredTime().getTime() / 1000 * 1000));
        return LocalCheckout.valid(order) ? null : "Stapleport requires a valid, non-split normal merchant order";
    }

    public UnifiedOrderRS pay(UnifiedOrderRQ request, PayOrder order, MchAppConfigContext context) throws Exception {
        var data = checkout.run(order, context, true);
        String url = data.getString("url");
        String origin = checkout.test ? "(?:https://[a-zA-Z0-9.-]+|http://127[.]0[.]0[.]1)" : "https://[a-zA-Z0-9.-]+";
        if (url == null || !url.matches(origin + "(:[0-9]{1,5})?/stapleport/checkout/[0-9a-f]{48}/")) {
            throw new IOException("Invalid checkout URL");
        }
        var status = ChannelRetMsg.waiting();
        status.setChannelOrderId(data.getString("ref"));
        var reply = new Redirect();
        reply.setPayData(url);
        reply.setChannelRetMsg(status);
        return reply;
    }

    public static class Redirect extends UnifiedOrderRS {
        public String buildPayDataType() {
            return CS.PAY_DATA_TYPE.PAY_URL;
        }

        public String buildPayData() {
            return getPayData();
        }
    }
}
