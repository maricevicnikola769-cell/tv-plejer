package rs.tvplejer;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;

public final class Net {
    /** Adresa uređaja u kućnoj mreži (radi i preko kabla i preko Wi-Fi-ja). */
    public static String localIp() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    public static String remoteUrl() {
        String ip = localIp();
        return ip == null ? null : "http://" + ip + ":" + App.PORT;
    }

    private Net() {}
}
