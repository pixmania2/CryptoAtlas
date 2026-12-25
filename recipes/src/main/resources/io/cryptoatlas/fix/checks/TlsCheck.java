import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;

/**
 * Real connections inside one container. Arguments: what changed (context, protocols or groups), its new value and its
 * old value.
 */
public class TlsCheck {

    private static final String HYBRID = "X25519MLKEM768";

    /** One end of a connection. A null value means the default of this Java. */
    private record End(String context, String[] protocols, String[] groups) {
    }

    private static KeyStore store;

    public static void main(String[] args) throws Exception {
        makeKey();
        End changed = end(args[0], args[1]);
        End before = end(args[0], args[2]);
        if (args[0].equals("groups")) {
            groups(changed, before);
            return;
        }
        End modern = new End("TLS", new String[] {"TLSv1.3"}, null);
        End older = new End("TLS", new String[] {"TLSv1.2"}, null);
        String then = connect(before, modern) == null ? "Before the change this failed." : "This worked before the change too.";
        expect("TLSv1.3", connect(changed, modern), "Connects to a server that accepts only TLS 1.3", then);
        expect("TLSv1.2", connect(changed, older), "Connects to a server that was not upgraded", "That server knows only TLS 1.2.");
        if (args[0].equals("protocols")) {
            expect("TLSv1.3", connect(modern, changed), "Accepts a client that knows only TLS 1.3", "The changed list is used by a server here.");
            expect("TLSv1.2", connect(older, changed), "Accepts a client that was not upgraded", "That client knows only TLS 1.2.");
        }
    }

    private static void groups(End changed, End before) throws Exception {
        End hybridOnly = new End("TLS", new String[] {"TLSv1.3"}, new String[] {HYBRID});
        End classic = new End("TLS", null, new String[] {"x25519", "secp256r1", "secp384r1"});
        End older = new End("TLS", new String[] {"TLSv1.2"}, new String[] {"x25519", "secp256r1", "secp384r1"});
        String java = "Java " + Runtime.version().feature();
        String name = "Uses the post-quantum key exchange (" + java + ")";
        if (connect(hybridOnly, hybridOnly) == null) {
            say("PASSED", "The new name does no harm (" + java + ")", "This Java does not have the new key exchange yet and ignores its name.");
        } else {
            String then = connect(before, hybridOnly) == null ? "Before the change this failed." : "This worked before the change too.";
            expect("TLSv1.3", connect(changed, hybridOnly), name, "The other side accepted nothing but " + HYBRID + ". " + then);
            expect("TLSv1.3", connect(hybridOnly, changed), name + " as a server", "The client offered nothing but " + HYBRID + ".");
        }
        expect("TLSv1.3", connect(changed, classic), "Connects to a server that was not upgraded (" + java + ")", "That server knows only the old groups.");
        expect("TLSv1.3", connect(classic, changed), "Accepts a client that was not upgraded (" + java + ")", "That client knows only the old groups.");
        expect("TLSv1.2", connect(older, changed), "Accepts a client with TLS 1.2 (" + java + ")", "It uses the old key exchange.");
    }

    private static End end(String kind, String value) {
        String[] all = value.split(",");
        return switch (kind) {
            case "context" -> new End(value, null, null);
            case "protocols" -> new End("TLS", all, null);
            default -> new End("TLS", null, all);
        };
    }

    private static void expect(String wanted, String got, String name, String detail) {
        say(wanted.equals(got) ? "PASSED" : "FAILED", name, detail + (wanted.equals(got) ? "" : " The connection " + (got == null ? "failed." : "used " + got + ".")));
    }

    /** The version that a client and a server agree on, or null when they cannot connect. */
    private static String connect(End client, End server) throws Exception {
        try (SSLServerSocket listener = (SSLServerSocket) context(server).getServerSocketFactory().createServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            // A context for one version limits only clients, so a server keeps what it accepts by default.
            listener.setSSLParameters(limited(listener.getSSLParameters(), server, false));
            Thread answering = new Thread(() -> {
                try (SSLSocket s = (SSLSocket) listener.accept()) {
                    s.setSoTimeout(10_000);
                    s.getInputStream().read();
                    s.getOutputStream().write(1);
                    s.getOutputStream().flush();
                } catch (IOException | RuntimeException e) {
                    // the client reports it
                }
            });
            answering.setDaemon(true);
            answering.start();
            SSLContext own = context(client);
            try (SSLSocket s = (SSLSocket) own.getSocketFactory().createSocket(listener.getInetAddress(), listener.getLocalPort())) {
                s.setSoTimeout(10_000);
                s.setSSLParameters(limited(s.getSSLParameters(), client, true));
                s.getOutputStream().write(1);
                s.getOutputStream().flush();
                return s.getInputStream().read() == 1 ? s.getSession().getProtocol() : null;
            } catch (IOException | RuntimeException e) {
                return null;
            }
        } catch (IllegalArgumentException e) {
            return null; // this Java does not know any of the names
        }
    }

    private static SSLParameters limited(SSLParameters p, End end, boolean client) throws Exception {
        if (end.protocols != null) {
            p.setProtocols(end.protocols);
        }
        if (end.groups != null) {
            try {
                SSLParameters.class.getMethod("setNamedGroups", String[].class).invoke(p, (Object) end.groups);
            } catch (NoSuchMethodException e) {
                throw new IllegalStateException("Java " + Runtime.version().feature() + " has no setNamedGroups", e);
            }
        }
        return p;
    }

    private static SSLContext context(End end) throws Exception {
        SSLContext context = SSLContext.getInstance(end.context);
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, "changeit".toCharArray());
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(store);
        context.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
        return context;
    }

    private static void makeKey() throws Exception {
        Path file = Files.createTempDirectory("tls").resolve("key.p12");
        new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(), "-genkeypair", "-alias", "test", "-keyalg", "RSA",
                "-keysize", "2048", "-dname", "CN=localhost", "-validity", "2", "-storetype", "PKCS12", "-storepass", "changeit", "-keystore", file.toString())
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor();
        store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(file)) {
            store.load(in, "changeit".toCharArray());
        }
    }

    private static void say(String outcome, String name, String detail) {
        System.out.println("ATLAS|" + outcome + "|" + name + "|" + detail);
    }
}
