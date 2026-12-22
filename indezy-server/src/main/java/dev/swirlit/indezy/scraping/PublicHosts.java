package dev.swirlit.indezy.scraping;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;

/**
 * The hosts a pasted link may make the server read: names on the public internet only. IP literals, single-label names
 * and private suffixes (a cluster's own services, a home network) are refused, and so is a name resolving to a loopback,
 * private, link-local, carrier-grade NAT, unique-local, multicast or unspecified address, so a link can reach neither the
 * cluster nor a cloud's metadata service (server-side request forgery). Every host of a reading is checked, redirects
 * included (see {@link SiteHttpClient#fetcherFor(String, java.util.function.Predicate)}).
 */
public final class PublicHosts {

    /** Resolves a host name; replaced in tests. */
    @FunctionalInterface
    public interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private static final List<String> PRIVATE_SUFFIXES = List.of(".internal", ".local", ".localhost", ".localdomain", ".lan",
        ".home", ".corp", ".intranet", ".private", ".svc", ".cluster.local", ".home.arpa", ".test", ".invalid", ".example");
    private static final int IPV4_BYTES = 4;
    private static final int CGNAT_FIRST = 100;
    private static final int CGNAT_SECOND_MIN = 64;
    private static final int CGNAT_SECOND_MAX = 127;
    private static final int UNIQUE_LOCAL_MASK = 0xfe;
    private static final int UNIQUE_LOCAL_PREFIX = 0xfc;

    private PublicHosts() {
    }

    /** Whether the server may read {@code host}: a public name, every address of which is public. */
    public static boolean isPublic(String host, Resolver resolver) {
        if (host == null || host.isBlank()) {
            return false;
        }
        String name = host.toLowerCase(Locale.ROOT);
        if (name.endsWith(".")) {
            name = name.substring(0, name.length() - 1);
        }
        if (!name.contains(".") || name.contains(":") || name.matches("[0-9.]+") || PRIVATE_SUFFIXES.stream().anyMatch(name::endsWith)) {
            return false;
        }
        try {
            InetAddress[] addresses = resolver.resolve(name);
            if (addresses.length == 0) {
                return false;
            }
            for (InetAddress address : addresses) {
                if (!isPublicAddress(address)) {
                    return false;
                }
            }
            return true;
        } catch (UnknownHostException e) {
            return false;
        }
    }

    /** Whether an address is on the public internet (rejecting RFC 1918, CGNAT, IETF/benchmark/reserved, ULA, NAT64). */
    public static boolean isPublicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress() || address.isSiteLocalAddress() ||
            address.isMulticastAddress()) {
            return false;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address && bytes.length == IPV4_BYTES) {
            int b0 = bytes[0] & 0xff;
            int b1 = bytes[1] & 0xff;
            int b2 = bytes[2] & 0xff;
            // 0.0.0.0/8, 100.64.0.0/10 (CGNAT), 192.0.0.0/24 (IETF), 192.0.2.0/24 (TEST-NET-1),
            // 198.18.0.0/15 (benchmarking), 198.51.100.0/24, 203.0.113.0/24, 240.0.0.0/4 (reserved/broadcast).
            if (b0 == 0 || b0 >= 240 ||
                (b0 == CGNAT_FIRST && b1 >= CGNAT_SECOND_MIN && b1 <= CGNAT_SECOND_MAX) ||
                (b0 == 192 && b1 == 0 && (b2 == 0 || b2 == 2)) ||
                (b0 == 198 && (b1 == 18 || b1 == 19)) ||
                (b0 == 198 && b1 == 51 && b2 == 100) ||
                (b0 == 203 && b1 == 0 && b2 == 113)) {
                return false;
            }
            return true;
        }
        if (address instanceof Inet6Address && bytes.length == 16) {
            int b0 = bytes[0] & 0xff;
            int b1 = bytes[1] & 0xff;
            int b2 = bytes[2] & 0xff;
            int b3 = bytes[3] & 0xff;
            // fc00::/7 (ULA), 64:ff9b::/96 & 64:ff9b:1::/48 (NAT64), 100::/64 (discard), 2001:db8::/32 (doc),
            // 2002::/16 (6to4 tunneling), 2001:0000::/32 (Teredo tunneling).
            if ((b0 & UNIQUE_LOCAL_MASK) == UNIQUE_LOCAL_PREFIX ||
                (b0 == 0x00 && b1 == 0x64 && b2 == 0xff && b3 == 0x9b) ||
                (b0 == 0x01 && b1 == 0x00 && b2 == 0x00 && b3 == 0x00) ||
                (b0 == 0x20 && b1 == 0x01 && b2 == 0x0d && b3 == 0xb8) ||
                (b0 == 0x20 && b1 == 0x02) ||
                (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00)) {
                return false;
            }
        }
        return true;
    }
}
