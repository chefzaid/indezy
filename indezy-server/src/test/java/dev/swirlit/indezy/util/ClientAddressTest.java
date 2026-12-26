package dev.swirlit.indezy.util;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

/** The address rate limits count: the ingress's last X-Forwarded-For entry behind a private address, else the connection's. */
class ClientAddressTest {

    @ParameterizedTest(name = "{0} forwarding [{1}] is {2}")
    @CsvSource(delimiter = '|', nullValues = "NULL", value = {
        // Behind the ingress: the entry it appended, whatever a client put before it.
        "10.42.0.7     | 203.0.113.9                 | 203.0.113.9",
        "10.42.0.7     | 6.6.6.6, 203.0.113.9        | 203.0.113.9",
        "172.16.3.1    | 203.0.113.9                 | 203.0.113.9",
        "192.168.1.20  | 203.0.113.9                 | 203.0.113.9",
        "127.0.0.1     | 203.0.113.9                 | 203.0.113.9",
        "::1           | 2001:db8::5                 | 2001:db8::5",
        "fd00:10::3    | 2001:db8::5                 | 2001:db8::5",
        "fc00::1       | 2001:db8::5                 | 2001:db8::5",
        // The connection's own address: no header, an empty one or an empty last entry.
        "10.42.0.7     | NULL                        | 10.42.0.7",
        "10.42.0.7     | '  '                        | 10.42.0.7",
        "10.42.0.7     | '203.0.113.9, '             | 10.42.0.7",
        "10.42.0.7     | ' , '                       | 10.42.0.7",
        // Public and CGNAT (mobile/ISP) connections send the header they like: not trusted.
        "100.64.0.1    | 203.0.113.9                 | 100.64.0.1",
        "100.127.255.1 | 203.0.113.9                 | 100.127.255.1",
        "198.51.100.4  | 203.0.113.9                 | 198.51.100.4",
        "100.128.0.1   | 203.0.113.9                 | 100.128.0.1",
        "2001:db8::7   | 203.0.113.9                 | 2001:db8::7",
        "fe00::1       | 203.0.113.9                 | fe00::1",
        // Never resolved as a host name.
        "localhost     | 203.0.113.9                 | localhost",
    })
    void readsTheAddressARequestCameFrom(String remote, String forwarded, String expected) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(remote);
        if (forwarded != null) {
            request.addHeader("X-Forwarded-For", forwarded);
        }
        assertThat(ClientAddress.of(request)).isEqualTo(expected);
    }

    @org.junit.jupiter.api.Test
    void usesTheLastForwardedHeaderWhenMultipleArePresent() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.42.0.7");
        request.addHeader("X-Forwarded-For", "6.6.6.6");
        request.addHeader("X-Forwarded-For", "198.51.100.4, 203.0.113.9");
        assertThat(ClientAddress.of(request)).isEqualTo("203.0.113.9");
    }

    @org.junit.jupiter.api.Test
    void handlesNullRemoteNullHeadersEnumerationBlankAndNullHeaderValues() {
        jakarta.servlet.http.HttpServletRequest nullRemote = org.mockito.Mockito.mock(jakarta.servlet.http.HttpServletRequest.class);
        org.mockito.Mockito.when(nullRemote.getRemoteAddr()).thenReturn(null);
        assertThat(ClientAddress.of(nullRemote)).isNull();

        jakarta.servlet.http.HttpServletRequest nullEnum = org.mockito.Mockito.mock(jakarta.servlet.http.HttpServletRequest.class);
        org.mockito.Mockito.when(nullEnum.getRemoteAddr()).thenReturn("10.0.0.1");
        org.mockito.Mockito.when(nullEnum.getHeaders("X-Forwarded-For")).thenReturn(null);
        org.mockito.Mockito.when(nullEnum.getHeader("X-Forwarded-For")).thenReturn("   ");
        assertThat(ClientAddress.of(nullEnum)).isEqualTo("10.0.0.1");

        jakarta.servlet.http.HttpServletRequest mixedEnum = org.mockito.Mockito.mock(jakarta.servlet.http.HttpServletRequest.class);
        org.mockito.Mockito.when(mixedEnum.getRemoteAddr()).thenReturn("10.0.0.1");
        java.util.List<String> values = java.util.Arrays.asList(null, "   ", "203.0.113.5");
        org.mockito.Mockito.when(mixedEnum.getHeaders("X-Forwarded-For")).thenReturn(java.util.Collections.enumeration(values));
        assertThat(ClientAddress.of(mixedEnum)).isEqualTo("203.0.113.5");
    }
}
