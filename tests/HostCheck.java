import com.jeequan.jeepay.core.entity.MchInfo;
import com.jeequan.jeepay.core.entity.PayOrder;
import com.jeequan.jeepay.core.model.params.NormalMchParams;
import com.jeequan.jeepay.pay.channel.stapleport.*;
import com.jeequan.jeepay.pay.model.MchAppConfigContext;
import com.jeequan.jeepay.pay.service.ConfigContextQueryService;
import com.jeequan.jeepay.pay.rqrs.msg.ChannelRetMsg.ChannelState;
import com.jeequan.jeepay.core.utils.SpringBeansUtil;
import com.jeequan.jeepay.pay.service.ChannelOrderReissueService;
import com.jeequan.jeepay.pay.service.PayOrderProcessService;
import com.jeequan.jeepay.service.impl.PayOrderService;
import org.springframework.context.support.GenericApplicationContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;

public class HostCheck {
    static final PayOrder order = new PayOrder();
    static final MchAppConfigContext app = new MchAppConfigContext();
    static LocalCheckout checkout;
    static String key;
    static StapleportPaymentService pay;
    static StapleportPayOrderQueryService query;
    static String address = "0x1111111111111111111111111111111111111111";

    static void inject(ChannelOrderReissueService target, String name, Object value) throws Exception {
        var field = ChannelOrderReissueService.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    static void reissue(ChannelState expected) throws Exception {
        int[] events = {0,0};
        try (var spring = new GenericApplicationContext()) {
            spring.getBeanFactory().registerSingleton("stapleportPayOrderQueryService", query);
            spring.refresh();
            new SpringBeansUtil().setApplicationContext(spring);
            var service = new ChannelOrderReissueService();
            inject(service, "configContextQueryService", new ConfigContextQueryService() {
                public MchAppConfigContext queryMchInfoAndAppInfo(String merchant, String appId) {
                    return app;
                }
            });
            inject(service, "payOrderService", new PayOrderService() {
                public boolean updateIng2Success(String id, String ref, String user) {
                    check(order.getPayOrderId().equals(id) && order.getChannelOrderNo().equals(ref));
                    return events[0]++ == 0;
                }
            });
            inject(service, "payOrderProcessService", new PayOrderProcessService() {
                public void confirmSuccess(PayOrder paid) {
                    check(paid == order);
                    events[1]++;
                }
            });
            for (int i=0; i<2; i++) check(service.processPayOrder(order).getChannelState() == expected);
            check(events[0] == (expected == ChannelState.WAITING ? 0 : 2));
            check(events[1] == (expected == ChannelState.WAITING ? 0 : 1));
        }
    }

    static void init(String script, String php, String mode, long deadline) {
        var config = new ConfigContextQueryService() {
            public NormalMchParams queryNormalMchParams(String mch, String app, String code) {
                return NormalMchParams.factory(code, "{\"treasury\":\"" + address + "\"}");
            }
        };
        checkout = new LocalCheckout(config, script, php, mode);
        pay = new StapleportPaymentService(checkout);
        query = new StapleportPayOrderQueryService(checkout);
        app.setMchNo("M1");
        app.setAppId("A1");
        app.setMchType(MchInfo.TYPE_NORMAL);
        order.setMchNo(app.getMchNo());
        order.setMchType(app.getMchType());
        order.setAppId(app.getAppId());
        order.setPayOrderId("P1234567890");
        order.setIfCode("stapleport");
        order.setWayCode("SP_COLLECT");
        order.setDivisionMode(PayOrder.DIVISION_MODE_FORBID);
        order.setAmount(85L);
        order.setCurrency("usd");
        order.setExpiredTime(new Date(deadline));
        order.setState(PayOrder.STATE_ING);
    }

    interface Action { void call() throws Exception; }

    static void reject(Action action) throws Exception {
        try { action.call(); } catch (Exception expected) { return; }
        throw new AssertionError("Accepted invalid order");
    }

    static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    static ChannelState state() throws Exception {
        return query.query(order, app).getChannelState();
    }

    static void view(String[] args, String expected) throws Exception {
        Path file = Path.of(args[0]).resolveSibling("guard.php");
        Process process = new ProcessBuilder(args[1], "-d", "display_errors=0", file.toString(), key).start();
        String result = new String(process.getInputStream().readAllBytes());
        if (process.waitFor() != 0 || !result.equals(expected)) {
            throw new AssertionError("Expected " + expected + ", got " + result);
        }
    }

    public static void main(String[] args) throws Exception {
        boolean test = args[2].equals("test");
        init(args[0], args[1], args[2], System.currentTimeMillis() + 900000);
        Path file = Path.of(args[0]).resolveSibling("lib/state");
        check(pay.isSupport("SP_COLLECT") && !pay.isSupport("ALI_APP"));
        check(pay.preCheck(null, order) == null);
        check(order.getExpiredTime().getTime() % 1000 == 0);
        var result = pay.pay(null, order, app);
        check(result.getChannelRetMsg().getChannelState() == ChannelState.WAITING);
        check(result.buildPayData().startsWith("https://example.org/stapleport/checkout/"));
        check(result.buildPayData().equals(pay.pay(null, order, app).buildPayData()));
        var ref = result.getChannelRetMsg().getChannelOrderId();
        order.setChannelOrderNo("wrong");
        reject(() -> state());
        order.setChannelOrderNo(ref);
        Files.writeString(file, "pending");
        key = result.buildPayData().split("/checkout/")[1].replace("/", "");
        view(args, "unavailable");
        var guard = new CheckoutGuard(new PayOrderService() {
            @Override
            public PayOrder queryMchOrder(String merchant, String id, String ref) {
                return order;
            }
        }, checkout);
        guard.afterPropertiesSet();
        try {
            Path probe = Path.of(args[0]).resolveSibling("stapleport-preflight.php");
            check(new ProcessBuilder(args[1], probe.toString()).inheritIO().start().waitFor() == 0);
            view(args, "pending");
            order.setChannelOrderNo("another");
            view(args, "review");
            order.setChannelOrderNo(ref);
            order.setState(PayOrder.STATE_SUCCESS);
            view(args, "review");
            order.setState(PayOrder.STATE_ING);
            order.setAmount(86L);
            view(args, "review");
            order.setAmount(85L);
            order.setWayCode("ALI_APP");
            view(args, "review");
            order.setWayCode("SP_COLLECT");
            order.setIfCode("other");
            view(args, "review");
            order.setIfCode("stapleport");
            order.setAppId("other");
            view(args, "review");
            order.setAppId("A1");
            var saved = order.getExpiredTime();
            order.setExpiredTime(new Date(1000));
            view(args, "review");
            order.setExpiredTime(saved);
            view(args, "pending");
            Files.writeString(file, "outage");
            view(args, "unavailable");
            Files.writeString(file, "pending");
            view(args, "confirming");
        } finally {
            guard.destroy();
        }
        check(state() == ChannelState.WAITING);
        order.setAmount(86L);
        reject(() -> state());
        order.setAmount(85L);
        app.setAppId("A2");
        reject(() -> state());
        order.setAppId("A2");
        reject(() -> state());
        app.setAppId("A1");
        order.setAppId("A1");
        var original = address;
        address = "0x2222222222222222222222222222222222222222";
        check(state() == ChannelState.WAITING);
        address = "";
        check(state() == ChannelState.WAITING);
        address = original;
        order.setCurrency("JPY");
        check(pay.preCheck(null, order) != null);
        order.setCurrency("usd");
        order.setState(PayOrder.STATE_SUCCESS);
        check(state() == ChannelState.UNKNOWN);
        order.setState(PayOrder.STATE_ING);
        Files.writeString(file, test ? "paid" : "simulated");
        reject(() -> state());
        Files.writeString(file, test ? "simulated" : "paid");
        var expected = test ? ChannelState.WAITING : ChannelState.CONFIRM_SUCCESS;
        check(state() == expected && state() == expected);
        reissue(expected);
        order.setExpiredTime(new Date(1000));
        reject(() -> state());
        System.out.println("Host checks passed " + args[2]);
    }
}
