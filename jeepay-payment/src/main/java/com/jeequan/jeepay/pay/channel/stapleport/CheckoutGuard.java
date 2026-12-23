package com.jeequan.jeepay.pay.channel.stapleport;

import com.jeequan.jeepay.core.entity.PayOrder;
import com.jeequan.jeepay.service.impl.PayOrderService;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

@Component
public final class CheckoutGuard implements InitializingBean, DisposableBean {
    private final PayOrderService orders;
    private final LocalCheckout checkout;
    private ServerSocketChannel server;
    private FileChannel lock;
    private Path socket;

    public CheckoutGuard(PayOrderService orders, LocalCheckout checkout) {
        this.orders = orders;
        this.checkout = checkout;
    }

    @Override
    public void afterPropertiesSet() {
        try {
            Path dir = Path.of(checkout.script).resolveSibling("stapleport-private");
            lock = FileChannel.open(dir.resolve("verify.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            if (lock.tryLock() == null) throw new IOException("Checkout guard busy");
            Path target = dir.resolve("verify.sock");
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                int mode = (int)Files.getAttribute(target, "unix:mode", LinkOption.NOFOLLOW_LINKS);
                if ((mode & 0170000) != 0140000) throw new IOException("Expected Unix socket");
                Files.delete(target);
            }
            socket = target;
            server = ServerSocketChannel.open(StandardProtocolFamily.UNIX);
            server.bind(UnixDomainSocketAddress.of(socket));
            Thread guard = new Thread(this::serve, "stapleport-order-check");
            guard.setDaemon(true);
            guard.start();
        } catch (Exception failure) {
            LoggerFactory.getLogger(CheckoutGuard.class).warn("Stapleport checkout unavailable. Check private directory and socket.", failure);
            try {
                destroy();
            } catch (IOException cleanup) {
                LoggerFactory.getLogger(CheckoutGuard.class).warn("Stapleport socket cleanup failed");
            }
        }
    }

    private void serve() {
        while (server.isOpen()) {
            try (SocketChannel client = server.accept()) {
                client.configureBlocking(false);
                ByteBuffer request = ByteBuffer.allocate(1024);
                long start = System.nanoTime();
                while (request.hasRemaining() && System.nanoTime()-start < TimeUnit.SECONDS.toNanos(1)) {
                    int count = client.read(request);
                    if (count < 0) break;
                    if (count == 0) {
                        Thread.sleep(5);
                    } else if (request.get(request.position()-1) == '\n') {
                        String line = StandardCharsets.UTF_8.decode(request.flip()).toString();
                        client.write(ByteBuffer.wrap(new byte[]{(byte)(open(line) ? '1' : '0')}));
                        break;
                    }
                }
            } catch (Exception failure) {
                if (server.isOpen()) LoggerFactory.getLogger(CheckoutGuard.class).warn("Stapleport order check unavailable");
            }
        }
    }

    private boolean open(String line) {
        String[] fields = line.split("\t", -1);
        if (fields.length != 8 || !fields[0].matches("P[0-9]{1,63}") || fields[2].isBlank()) return false;
        PayOrder row = orders.queryMchOrder(fields[2], fields[0], null);
        if (row == null || !LocalCheckout.valid(row) || !Byte.valueOf(PayOrder.STATE_ING).equals(row.getState())
            || row.getChannelOrderNo() == null) return false;
        return line.equals(String.join("\t", row.getPayOrderId(), row.getChannelOrderNo(), row.getMchNo(),
            row.getAppId(), row.getCurrency().toUpperCase(Locale.ROOT), Long.toString(row.getAmount()),
            Long.toString(row.getExpiredTime().getTime()/1000), checkout.test ? "test" : "bsc") + "\n");
    }

    @Override
    public void destroy() throws IOException {
        try {
            if (server != null) server.close();
            if (socket != null) Files.deleteIfExists(socket);
        } finally {
            if (lock != null) lock.close();
        }
    }
}
