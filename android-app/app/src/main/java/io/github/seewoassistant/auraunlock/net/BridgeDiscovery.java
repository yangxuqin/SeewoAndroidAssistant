package io.github.seewoassistant.auraunlock.net;

import org.json.JSONObject;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** UDP broadcast discovery for the Windows bridge. The reply never contains the token. */
public final class BridgeDiscovery {
    public static final int DISCOVERY_PORT = 18924;
    private static final String MAGIC = "AURA_DISCOVER_V1";

    public static final class Device {
        public final String host;
        public final int port;
        public final String name;
        public final String version;

        Device(String host, int port, String name, String version) {
            this.host = host;
            this.port = port;
            this.name = name;
            this.version = version;
        }
    }

    private BridgeDiscovery() {
    }

    public static List<Device> discover(long timeoutMs) throws IOException {
        Map<String, Device> found = new LinkedHashMap<>();
        DatagramSocket socket = new DatagramSocket();
        try {
            socket.setBroadcast(true);
            socket.setSoTimeout(250);
            byte[] payload = MAGIC.getBytes(StandardCharsets.UTF_8);
            Set<InetAddress> targets = new LinkedHashSet<>();
            try {
                targets.add(InetAddress.getByName("255.255.255.255"));
            } catch (Exception ignored) {
                // Fall back to per-interface broadcast addresses.
            }
            try {
                Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
                if (interfaces != null) {
                    while (interfaces.hasMoreElements()) {
                        NetworkInterface nif = interfaces.nextElement();
                        if (!nif.isUp() || nif.isLoopback()) continue;
                        for (InterfaceAddress address : nif.getInterfaceAddresses()) {
                            if (address.getBroadcast() != null) targets.add(address.getBroadcast());
                        }
                    }
                }
            } catch (Exception ignored) {
                // Some devices reject interface enumeration; the global broadcast may still work.
            }
            for (InetAddress target : targets) {
                try {
                    socket.send(new DatagramPacket(payload, payload.length, target, DISCOVERY_PORT));
                } catch (Exception ignored) {
                    // Try the other broadcast targets.
                }
            }

            long deadline = System.currentTimeMillis() + timeoutMs;
            byte[] buffer = new byte[2048];
            while (System.currentTimeMillis() < deadline) {
                try {
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    socket.receive(packet);
                    String text = new String(packet.getData(), packet.getOffset(), packet.getLength(), StandardCharsets.UTF_8);
                    JSONObject json;
                    try {
                        json = new JSONObject(text);
                    } catch (Exception ignored) {
                        continue;
                    }
                    if (!"seewo-aura-bridge".equals(json.optString("service", ""))) continue;
                    InetAddress address = packet.getAddress();
                    if (address == null) continue;
                    String host = address.getHostAddress();
                    if (host == null || host.isEmpty()) continue;
                    int port = json.optInt("port", BridgeApi.DEFAULT_PORT);
                    if (port < 1 || port > 65535) continue;
                    String name = json.optString("name", "");
                    if (name.trim().isEmpty()) name = host;
                    String version = json.optString("version", "");
                    found.put(host, new Device(host, port, name, version));
                } catch (SocketTimeoutException ignored) {
                    // Keep listening until the discovery deadline.
                }
            }
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) {
                // Nothing else to release.
            }
        }
        List<Device> devices = new ArrayList<>(found.values());
        Collections.sort(devices, new Comparator<Device>() {
            @Override
            public int compare(Device left, Device right) {
                int byName = left.name.compareToIgnoreCase(right.name);
                return byName != 0 ? byName : left.host.compareTo(right.host);
            }
        });
        return devices;
    }
}
