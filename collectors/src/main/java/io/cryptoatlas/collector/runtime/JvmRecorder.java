package io.cryptoatlas.collector.runtime;

import com.sun.tools.attach.AttachNotSupportedException;
import com.sun.tools.attach.VirtualMachine;
import jdk.management.jfr.EventTypeInfo;
import jdk.management.jfr.FlightRecorderMXBean;

import javax.management.MBeanServerConnection;
import javax.management.remote.JMXConnector;
import javax.management.remote.JMXConnectorFactory;
import javax.management.remote.JMXServiceURL;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Records a Java program that is already running, through the JVM's own management interface. The operating system
 * allows this only for programs of the same user.
 */
public final class JvmRecorder {

    /** @param name main class or jar */
    public record Program(String id, String name) {
    }

    private static final List<String> EVENTS = List.of("jdk.SecurityProviderService", "jdk.TLSHandshake", "jdk.X509Certificate");

    private JvmRecorder() {
    }

    public static List<Program> programs() {
        String self = String.valueOf(ProcessHandle.current().pid());
        return VirtualMachine.list().stream().filter(v -> !v.id().equals(self))
                .map(v -> new Program(v.id(), v.displayName().isBlank() ? "(no name)" : v.displayName().split(" ")[0])).toList();
    }

    /** Records for the given time and writes the result. Returns the events this JVM cannot record. */
    public static List<String> record(String processId, Duration time, Path out) throws IOException, InterruptedException {
        VirtualMachine machine;
        try {
            machine = VirtualMachine.attach(processId);
        } catch (AttachNotSupportedException e) {
            throw new IOException("Process " + processId + " does not accept a connection", e);
        }
        try {
            String address = machine.startLocalManagementAgent();
            try (JMXConnector connector = JMXConnectorFactory.connect(new JMXServiceURL(address))) {
                return record(connector.getMBeanServerConnection(), time, out);
            }
        } finally {
            machine.detach();
        }
    }

    private static List<String> record(MBeanServerConnection server, Duration time, Path out) throws IOException, InterruptedException {
        FlightRecorderMXBean recorder = ManagementFactory.newPlatformMXBeanProxy(server,
                FlightRecorderMXBean.MXBEAN_NAME, FlightRecorderMXBean.class);
        List<String> available = recorder.getEventTypes().stream().map(EventTypeInfo::getName).toList();
        Map<String, String> settings = new HashMap<>();
        for (String event : EVENTS) {
            settings.put(event + "#enabled", "true");
            settings.put(event + "#stackTrace", "true");
            settings.put(event + "#threshold", "0 ms");
        }
        long id = recorder.newRecording();
        try {
            recorder.setRecordingSettings(id, settings);
            recorder.startRecording(id);
            Thread.sleep(time);
            recorder.stopRecording(id);
            long stream = recorder.openStream(id, null);
            try (OutputStream file = Files.newOutputStream(out)) {
                for (byte[] part = recorder.readStream(stream); part != null; part = recorder.readStream(stream)) {
                    file.write(part);
                }
            } finally {
                recorder.closeStream(stream);
            }
        } finally {
            recorder.closeRecording(id);
        }
        return EVENTS.stream().filter(e -> !available.contains(e)).toList();
    }
}
