package com.jeequan.jeepay.pay.channel.stapleport;

import com.alibaba.fastjson.JSONObject;
import com.jeequan.jeepay.core.entity.MchInfo;
import com.jeequan.jeepay.core.entity.PayOrder;
import com.jeequan.jeepay.core.model.params.stapleport.StapleportNormalMchParams;
import com.jeequan.jeepay.pay.model.MchAppConfigContext;
import com.jeequan.jeepay.pay.service.ConfigContextQueryService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public final class LocalCheckout {
    static final String CODE = "stapleport";
    static final String WAY = "SP_COLLECT";
    private final ConfigContextQueryService config;
    final String script;
    private final String php;
    private final Semaphore slots = new Semaphore(4);
    final boolean test;

    public LocalCheckout(ConfigContextQueryService config,
                         @Value("${stapleport.script:/opt/jeepay-collect/bridge/order.php}") String script,
                         @Value("${stapleport.php:/usr/bin/php}") String php,
                         @Value("${stapleport.mode:test}") String mode) {
        if (!Path.of(script).isAbsolute() || !Path.of(php).isAbsolute() ||
            !("test".equals(mode) || "bsc".equals(mode))) throw new IllegalArgumentException("Stapleport settings");
        this.config = config;
        this.script = script;
        this.php = php;
        this.test = "test".equals(mode);
    }

    static boolean valid(PayOrder order) {
        return CODE.equals(order.getIfCode()) && WAY.equals(order.getWayCode())
            && Byte.valueOf(MchInfo.TYPE_NORMAL).equals(order.getMchType())
            && Byte.valueOf(PayOrder.DIVISION_MODE_FORBID).equals(order.getDivisionMode())
            && order.getAmount() != null && order.getAmount() > 0 && order.getAmount() <= 9999999999L
            && order.getCurrency() != null && order.getCurrency().matches("(?i)USD|CNY|EUR")
            && order.getExpiredTime() != null && order.getExpiredTime().getTime() > System.currentTimeMillis()
            && order.getPayOrderId() != null && order.getPayOrderId().matches("P[0-9]{1,63}")
            && order.getMchNo() != null && !order.getMchNo().isBlank()
            && order.getAppId() != null && !order.getAppId().isBlank();
    }

    JSONObject run(PayOrder order, MchAppConfigContext context, boolean create) throws Exception {
        if (!valid(order) || !order.getMchNo().equals(context.getMchNo()) ||
            !order.getAppId().equals(context.getAppId()) || !order.getMchType().equals(context.getMchType()) ||
            (create ? order.getChannelOrderNo() != null : order.getChannelOrderNo() == null)) {
            throw new IllegalArgumentException("Invalid order context");
        }
        JSONObject input = new JSONObject();
        input.put("action", create ? "create" : "query");
        input.put("mode", test ? "test" : "bsc");
        input.put("id", order.getPayOrderId());
        input.put("ref", order.getChannelOrderNo());
        input.put("merchant", order.getMchNo());
        input.put("app", order.getAppId());
        input.put("currency", order.getCurrency().toUpperCase(Locale.ROOT));
        input.put("cents", order.getAmount());
        input.put("deadline", order.getExpiredTime().getTime() / 1000);
        if (create) {
            if (!(config.queryNormalMchParams(order.getMchNo(), order.getAppId(), CODE)
                instanceof StapleportNormalMchParams params) || params.getTreasury() == null ||
                !params.getTreasury().matches("0x[0-9a-fA-F]{40}")) throw new IllegalStateException("Missing treasury");
            input.put("treasury", params.getTreasury());
        }
        JSONObject result = execute(input);
        if (!order.getPayOrderId().equals(result.get("id")) ||
            !Integer.valueOf(test ? 78756 : 56).equals(result.get("chain")) ||
            !(result.get("ref") instanceof String ref) || !ref.matches("[a-zA-Z0-9_-]{4,40}") ||
            (!create && !Objects.equals(order.getChannelOrderNo(), ref)) || !valid(order)) {
            throw new IOException("Mismatched checkout");
        }
        return result;
    }

    private JSONObject execute(JSONObject input) throws Exception {
        if (!slots.tryAcquire()) throw new IOException("Checkout busy");
        try {
            var builder = new ProcessBuilder(php, "-d", "display_errors=0", script);
            builder.environment().clear();
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process process = builder.start();
            try (var response = process.getInputStream()) {
                try (var request = process.getOutputStream()) {
                    request.write(input.toJSONString().getBytes(StandardCharsets.UTF_8));
                }
                if (!process.waitFor(45, TimeUnit.SECONDS) || process.exitValue() != 0) {
                    throw new IOException("Checkout unavailable");
                }
                byte[] bytes = response.readNBytes(4097);
                if (bytes.length > 4096) throw new IOException("Oversized reply");
                return JSONObject.parseObject(new String(bytes, StandardCharsets.UTF_8));
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
        } finally {
            slots.release();
        }
    }
}
