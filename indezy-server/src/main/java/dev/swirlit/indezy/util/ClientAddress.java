package dev.swirlit.indezy.util;

import jakarta.servlet.http.HttpServletRequest;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Enumeration;

/**
 * The address a request came from. Behind the cluster's ingress the connection comes from a private address, and the
 * ingress appends the client's to {@code X-Forwarded-For}: its last entry is the one to trust, since a client can send
 * that header with any first entries.
 */
public final class ClientAddress {

    private ClientAddress() {
    }

    public static String of(HttpServletRequest request) {
        String remote = request.getRemoteAddr();
        if (!isProxy(remote)) {
            return remote;
        }
        String forwarded = lastForwardedHeader(request);
        if (forwarded == null || forwarded.isBlank()) {
            return remote;
        }
        String[] hops = forwarded.split(",");
        String last = hops[hops.length - 1].strip();
        return last.isEmpty() ? remote : last;
    }

    private static String lastForwardedHeader(HttpServletRequest request) {
        Enumeration<String> headers = request.getHeaders("X-Forwarded-For");
        if (headers == null || !headers.hasMoreElements()) {
            return request.getHeader("X-Forwarded-For");
        }
        String last = null;
        while (headers.hasMoreElements()) {
            String value = headers.nextElement();
            if (value != null && !value.isBlank()) {
                last = value;
            }
        }
        return last;
    }

    private static boolean isProxy(String address) {
        if (address == null || !address.matches("[0-9a-fA-F:.]+")) {
            return false;
        }
        try {
            InetAddress parsed = InetAddress.getByName(address);
            byte[] bytes = parsed.getAddress();
            // Only true local/cluster proxy ranges (loopback, RFC 1918 site-local, IPv6 ULA fc00::/7);
            // never CGNAT (100.64.0.0/10) which mobile/ISP clients use directly.
            boolean uniqueLocal = bytes.length == 16 && (bytes[0] & 0xFE) == 0xFC;
            return parsed.isLoopbackAddress() || parsed.isSiteLocalAddress() || uniqueLocal;
        } catch (UnknownHostException e) {
            return false;
        }
    }
}
