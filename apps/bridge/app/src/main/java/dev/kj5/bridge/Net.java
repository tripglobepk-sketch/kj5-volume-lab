package dev.kj5.bridge;

import android.content.Context;
import android.net.wifi.WifiManager;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.Enumeration;

/** The phone's address on the WiFi it is joined to, so the tunnel is not guessed. */
final class Net {

    private Net() {
    }

    static String ip(Context c) {
        String wifi = wifiIp(c);
        if (wifi != null) {
            return wifi;
        }
        String fallback = interfaceIp();
        return fallback != null ? fallback : "no WiFi";
    }

    /** The address WifiManager knows; the int is little-endian, hence the byte order. */
    private static String wifiIp(Context c) {
        try {
            WifiManager wifi = (WifiManager) c.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wifi == null) {
                return null;
            }
            int ip = wifi.getConnectionInfo().getIpAddress();
            if (ip == 0) {
                return null;
            }
            return (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "."
                    + ((ip >> 16) & 0xff) + "." + ((ip >> 24) & 0xff);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String interfaceIp() {
        try {
            Enumeration<NetworkInterface> all = NetworkInterface.getNetworkInterfaces();
            if (all == null) {
                return null;
            }
            for (NetworkInterface card : Collections.list(all)) {
                if (card == null || !card.isUp() || card.isLoopback()) {
                    continue;
                }
                for (InetAddress address : Collections.list(card.getInetAddresses())) {
                    if (address instanceof Inet4Address && address.isSiteLocalAddress()) {
                        return address.getHostAddress();
                    }
                }
            }
        } catch (Throwable ignored) {
            // no address on this WiFi
        }
        return null;
    }
}
