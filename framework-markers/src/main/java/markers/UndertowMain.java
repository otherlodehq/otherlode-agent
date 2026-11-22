package markers;

import io.undertow.Handlers;
import io.undertow.Undertow;
import io.undertow.server.HttpHandler;
import io.undertow.server.RoutingHandler;
import java.net.InetSocketAddress;

public final class UndertowMain {
    private static final HttpHandler PLAIN = exchange -> exchange.getResponseSender().send("ok");

    private static Undertow server(int port, HttpHandler handler) {
        return Undertow.builder().addHttpListener(port, "127.0.0.1").setHandler(handler).build();
    }

    private static int port(Undertow server) {
        return ((InetSocketAddress) server.getListenerInfo().get(0).getAddress()).getPort();
    }

    private static RoutingHandler routing() {
        return Handlers.routing().get("/", PLAIN);
    }

    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "baseline" -> {
                Undertow server = server(0, Handlers.path(PLAIN).addPrefixPath("/plain", PLAIN));
                server.start();
                Support.answered(Support.get(port(server)));
                server.stop();
            }
            case "configured" -> {
                server(0, routing());
                System.out.println("built");
            }
            case "serving" -> {
                Undertow server = server(0, routing());
                server.start();
                Support.answered(Support.get(port(server)));
                server.stop();
            }
            default -> throw new IllegalArgumentException(args[0]);
        }
        Support.finish();
    }
}
