package dev.swirlit.indezy.push;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PushServiceTest {

    @Test
    void reachesOnlyThePushServicesOfKnownBrowsers() {
        assertThat(PushService.allowed("https://fcm.googleapis.com/fcm/send/abc")).isTrue();
        assertThat(PushService.allowed("https://updates.push.services.mozilla.com/wpush/v2/abc")).isTrue();
        assertThat(PushService.allowed("https://web.push.apple.com/QGuQ")).isTrue();
        assertThat(PushService.allowed("https://wns2-par02p.notify.windows.com/w/?token=abc")).isTrue();
        assertThat(PushService.allowed("http://fcm.googleapis.com/fcm/send/abc")).isFalse();
        assertThat(PushService.allowed("https://fcm.googleapis.com:8443/fcm/send/abc")).isFalse();
        assertThat(PushService.allowed("https://evil.example/fcm.googleapis.com")).isFalse();
        assertThat(PushService.allowed("https://fcm.googleapis.com.evil.example/x")).isFalse();
        assertThat(PushService.allowed("https://user@fcm.googleapis.com/x")).isFalse();
        assertThat(PushService.allowed("https://169.254.169.254/latest")).isFalse();
        assertThat(PushService.allowed("https:///no-host")).isFalse();
        assertThat(PushService.allowed("not a url at all")).isFalse();
    }

    @Test
    void saysPushIsOffWithoutBothKeys() {
        assertThat(new PushProperties(null, null).configured()).isFalse();
        assertThat(new PushProperties("public", " ").configured()).isFalse();
        assertThat(new PushProperties("public", "private").configured()).isTrue();
        assertThat(new PushProperties("public", "private").toString()).doesNotContain("private");
    }

    @Test
    void readsTheEventsAnAccountTurnedOff() {
        dev.swirlit.indezy.model.User user = new dev.swirlit.indezy.model.User();
        org.assertj.core.api.Assertions.assertThat(PushService.eventsOff(user)).isEmpty();
        user.setPushEventsOff("MESSAGES, GONE_EVENT,FOLLOW_UPS");
        org.assertj.core.api.Assertions.assertThat(PushService.eventsOff(user)).containsExactlyInAnyOrder(PushEvent.MESSAGES, PushEvent.FOLLOW_UPS);
    }

    private static dev.swirlit.indezy.model.User account(long id, String language, String eventsOff) {
        dev.swirlit.indezy.model.User user = new dev.swirlit.indezy.model.User();
        user.setId(id);
        user.setLanguagePreference(language);
        user.setPushEventsOff(eventsOff);
        return user;
    }

    private static dev.swirlit.indezy.model.PushSubscription browser(long userId, String endpoint) {
        dev.swirlit.indezy.model.PushSubscription subscription = new dev.swirlit.indezy.model.PushSubscription();
        subscription.setUserId(userId);
        subscription.setEndpoint(endpoint);
        return subscription;
    }

    @Test
    void tellsEachAccountsBrowsersInItsLanguageAndNoneWhoTurnedTheEventOff() {
        dev.swirlit.indezy.repository.PushSubscriptionRepository subscriptions =
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.PushSubscriptionRepository.class);
        dev.swirlit.indezy.repository.UserRepository users = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        PushService service = org.mockito.Mockito.spy(new PushService(new PushProperties("public", "private"), subscriptions, users,
            Runnable::run, tools.jackson.databind.json.JsonMapper.builder().build(), java.time.Clock.systemUTC(),
            new dev.swirlit.indezy.mail.MailProperties("re_x", "Indezy <noreply@swirlit.dev>", "https://indezy.example", "https://api.resend.com")));
        org.mockito.Mockito.doNothing().when(service).send(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        dev.swirlit.indezy.model.User u1 = account(1L, "en-GB", null);
        dev.swirlit.indezy.model.User u2 = account(2L, null, "NETWORK");
        dev.swirlit.indezy.model.User u3 = account(3L, "fr", "MESSAGES, UNKNOWN");
        org.mockito.Mockito.when(users.findAllById(org.mockito.ArgumentMatchers.any()))
            .thenAnswer(inv -> {
                java.util.List<dev.swirlit.indezy.model.User> found = new java.util.ArrayList<>();
                for (Long id : (Iterable<Long>) inv.getArgument(0)) {
                    if (id == 1L) {
                        found.add(u1);
                    } else if (id == 2L) {
                        found.add(u2);
                    } else if (id == 3L) {
                        found.add(u3);
                    }
                }
                return found;
            });
        dev.swirlit.indezy.model.PushSubscription laptop = browser(1L, "https://fcm.googleapis.com/a");
        dev.swirlit.indezy.model.PushSubscription phone = browser(1L, "https://web.push.apple.com/b");
        dev.swirlit.indezy.model.PushSubscription other = browser(3L, "https://fcm.googleapis.com/c");
        dev.swirlit.indezy.model.PushSubscription nullLangDev = browser(2L, "https://fcm.googleapis.com/d");
        org.mockito.Mockito.when(subscriptions.findByUserIdIn(org.mockito.ArgumentMatchers.any()))
            .thenAnswer(inv -> {
                java.util.Collection<Long> ids = inv.getArgument(0);
                java.util.List<dev.swirlit.indezy.model.PushSubscription> res = new java.util.ArrayList<>();
                if (ids.contains(1L)) {
                    res.add(laptop);
                    res.add(phone);
                }
                if (ids.contains(2L)) {
                    res.add(nullLangDev);
                }
                if (ids.contains(3L)) {
                    res.add(other);
                }
                return res;
            });
        java.util.Map<dev.swirlit.indezy.model.enums.DocumentLanguage, String[]> texts = java.util.Map.of(
            dev.swirlit.indezy.model.enums.DocumentLanguage.EN, new String[] {"New message", "Léa wrote to you"},
            dev.swirlit.indezy.model.enums.DocumentLanguage.FR, new String[] {"Nouveau message", "Léa vous a écrit"});

        service.notify(PushEvent.MESSAGES, java.util.List.of(1L, 2L, 3L, 4L), texts, "/network/messages/7");

        // Alice in English on both her browsers; the account that turned messages off and the one gone are skipped.
        org.mockito.Mockito.verify(service).send(laptop, "New message", "Léa wrote to you", "/network/messages/7");
        org.mockito.Mockito.verify(service).send(phone, "New message", "Léa wrote to you", "/network/messages/7");
        org.mockito.Mockito.verify(service, org.mockito.Mockito.never()).send(org.mockito.ArgumentMatchers.eq(other),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());

        // An event left on reaches the French account in French; null language preference defaults to FR too.
        service.notify(PushEvent.MESSAGES, java.util.List.of(2L), texts, "/network");
        org.mockito.Mockito.verify(service).send(nullLangDev, "Nouveau message", "Léa vous a écrit", "/network");

        service.notify(PushEvent.NETWORK, java.util.List.of(3L), texts, "/network");
        org.mockito.Mockito.verify(service).send(other, "Nouveau message", "Léa vous a écrit", "/network");
        service.notify(PushEvent.NETWORK, java.util.List.of(), texts, "/network");
        PushService off = new PushService(new PushProperties(null, null), subscriptions, users, Runnable::run,
            tools.jackson.databind.json.JsonMapper.builder().build(), java.time.Clock.systemUTC(), null);
        off.notify(PushEvent.NETWORK, java.util.List.of(3L), texts, "/network");
        org.mockito.Mockito.verify(users, org.mockito.Mockito.times(3)).findAllById(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void sendsTheEncryptedMessageSignedForThePushServiceAndDropsASubscriptionItNoLongerKnows() throws Exception {
        java.security.KeyPair browser = WebPushCrypto.generate();
        byte[] browserKey = WebPushCrypto.point((java.security.interfaces.ECPublicKey) browser.getPublic());
        byte[] secret = new byte[16];
        new java.security.SecureRandom().nextBytes(secret);
        java.util.Base64.Encoder url = java.util.Base64.getUrlEncoder().withoutPadding();
        String[] vapid = WebPushCrypto.newVapidKeys();
        java.util.concurrent.atomic.AtomicInteger status = new java.util.concurrent.atomic.AtomicInteger(201);
        java.util.Map<String, String> seen = new java.util.concurrent.ConcurrentHashMap<>();
        java.util.concurrent.atomic.AtomicReference<byte[]> body = new java.util.concurrent.atomic.AtomicReference<>();
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/push", exchange -> {
            seen.put("authorization", exchange.getRequestHeaders().getFirst("Authorization"));
            seen.put("encoding", exchange.getRequestHeaders().getFirst("Content-Encoding"));
            seen.put("ttl", exchange.getRequestHeaders().getFirst("TTL"));
            body.set(exchange.getRequestBody().readAllBytes());
            exchange.sendResponseHeaders(status.get(), -1);
            exchange.close();
        });
        server.start();
        try {
            dev.swirlit.indezy.repository.PushSubscriptionRepository subscriptions =
                org.mockito.Mockito.mock(dev.swirlit.indezy.repository.PushSubscriptionRepository.class);
            PushService service = new PushService(new PushProperties(vapid[0], vapid[1]), subscriptions,
                org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class), Runnable::run,
                tools.jackson.databind.json.JsonMapper.builder().build(), java.time.Clock.systemUTC(),
                new dev.swirlit.indezy.mail.MailProperties("re_x", "Indezy <noreply@swirlit.dev>", "https://indezy.example", "https://api.resend.com"));
            dev.swirlit.indezy.model.PushSubscription subscription = browser(1L, "http://127.0.0.1:" + server.getAddress().getPort() + "/push/abc");
            subscription.setP256dh(url.encodeToString(browserKey));
            subscription.setAuth(url.encodeToString(secret));

            // Defense-in-depth: disallowed endpoint is refused before making any outbound request
            service.send(subscription, "Blocked", "Should not send", "/");
            assertThat(seen).isEmpty();

            // Enable local loopback for wire-level encryption/VAPID/410/404 test
            service.allowUncheckedEndpointsForTest();
            service.send(subscription, "New message", "Léa wrote to you", "/network/messages/7");

            assertThat(seen.get("authorization")).startsWith("vapid t=").endsWith(", k=" + vapid[0]);
            assertThat(seen).containsEntry("encoding", "aes128gcm").containsEntry("ttl", String.valueOf(PushService.TTL.toSeconds()));
            String payload = new String(WebPushCrypto.decrypt(body.get(), (java.security.interfaces.ECPrivateKey) browser.getPrivate(), browserKey,
                secret), java.nio.charset.StandardCharsets.UTF_8);
            assertThat(payload).contains("\"title\":\"New message\"", "Léa wrote to you", "/network/messages/7");
            org.mockito.Mockito.verify(subscriptions, org.mockito.Mockito.never()).deleteByEndpoint(org.mockito.ArgumentMatchers.any());

            // An error keeps the subscription; one the push service no longer knows goes.
            status.set(500);
            service.send(subscription, "t", "b", "/");
            org.mockito.Mockito.verify(subscriptions, org.mockito.Mockito.never()).deleteByEndpoint(org.mockito.ArgumentMatchers.any());
            status.set(410);
            service.send(subscription, "t", "b", "/");
            org.mockito.Mockito.verify(subscriptions).deleteByEndpoint(subscription.getEndpoint());
            status.set(404);
            service.send(subscription, "t", "b", "/");
            org.mockito.Mockito.verify(subscriptions, org.mockito.Mockito.times(2)).deleteByEndpoint(subscription.getEndpoint());

            // Malformed endpoint / crypto exception caught cleanly without propagating
            dev.swirlit.indezy.model.PushSubscription broken = browser(1L, "not a uri");
            service.send(broken, "t", "b", "/");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void managesSubscriptionsEventsAndTestNotifications() {
        dev.swirlit.indezy.repository.PushSubscriptionRepository subscriptions =
            org.mockito.Mockito.mock(dev.swirlit.indezy.repository.PushSubscriptionRepository.class);
        dev.swirlit.indezy.repository.UserRepository users = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        PushService unconfigured = new PushService(new PushProperties(null, null), subscriptions, users, Runnable::run,
            tools.jackson.databind.json.JsonMapper.builder().build(), java.time.Clock.systemUTC(), null);
        assertThat(unconfigured.available()).isFalse();
        assertThat(unconfigured.key().publicKey()).isNull();
        PushDtos.Subscription subReq = new PushDtos.Subscription("https://fcm.googleapis.com/fcm/send/1", new PushDtos.Keys("k", "a"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> unconfigured.subscribe(1L, subReq))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> unconfigured.sendTest(1L))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);

        PushService service = org.mockito.Mockito.spy(new PushService(new PushProperties("pub", "priv"), subscriptions, users,
            Runnable::run, tools.jackson.databind.json.JsonMapper.builder().build(), java.time.Clock.systemUTC(), null));
        assertThat(service.available()).isTrue();
        assertThat(service.key().publicKey()).isEqualTo("pub");

        // Disallowed host rejected
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.subscribe(1L,
            new PushDtos.Subscription("https://evil.example/push", new PushDtos.Keys("k", "a"))))
            .isInstanceOf(IllegalArgumentException.class);

        // Max per account enforced for new browser, allowed when updating same user's existing browser
        java.util.List<dev.swirlit.indezy.model.PushSubscription> ten = java.util.stream.IntStream.range(0, 10)
            .mapToObj(i -> browser(1L, "https://fcm.googleapis.com/" + i)).toList();
        org.mockito.Mockito.when(subscriptions.findByUserId(1L)).thenReturn(ten);
        org.mockito.Mockito.when(subscriptions.findByEndpoint(subReq.endpoint())).thenReturn(java.util.Optional.empty());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.subscribe(1L, subReq))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);

        dev.swirlit.indezy.model.PushSubscription existing = browser(1L, subReq.endpoint());
        existing.setId(5L);
        org.mockito.Mockito.when(subscriptions.findByEndpoint(subReq.endpoint())).thenReturn(java.util.Optional.of(existing));
        service.subscribe(1L, subReq);
        org.mockito.Mockito.verify(subscriptions).saveAndFlush(existing);

        service.unsubscribe(1L, subReq.endpoint());
        org.mockito.Mockito.verify(subscriptions).deleteByUserIdAndEndpoint(1L, subReq.endpoint());

        // listSubscriptions handles valid host, null host, and invalid URI
        dev.swirlit.indezy.model.PushSubscription noHost = browser(1L, "mailto:test@example.com");
        dev.swirlit.indezy.model.PushSubscription badUri = browser(1L, "http://bad host");
        org.mockito.Mockito.when(subscriptions.findByUserId(1L)).thenReturn(java.util.List.of(existing, noHost, badUri));
        assertThat(service.listSubscriptions(1L).stream().map(PushDtos.Device::host))
            .containsExactly("fcm.googleapis.com", "browser", "browser");

        // deleteSubscription found and not found
        org.mockito.Mockito.when(subscriptions.findByIdAndUserId(5L, 1L)).thenReturn(java.util.Optional.of(existing));
        service.deleteSubscription(1L, 5L);
        org.mockito.Mockito.verify(subscriptions).delete(existing);
        org.mockito.Mockito.when(subscriptions.findByIdAndUserId(99L, 1L)).thenReturn(java.util.Optional.empty());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.deleteSubscription(1L, 99L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);

        // sendTest: empty devices rejected, EN and FR sent
        org.mockito.Mockito.when(subscriptions.findByUserId(2L)).thenReturn(java.util.List.of());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.sendTest(2L))
            .isInstanceOf(dev.swirlit.indezy.exception.InvalidStateException.class);
        org.mockito.Mockito.doNothing().when(service).send(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.when(subscriptions.findByUserId(1L)).thenReturn(java.util.List.of(existing));
        org.mockito.Mockito.when(users.findById(1L)).thenReturn(java.util.Optional.of(account(1L, "en", null)));
        service.sendTest(1L);
        org.mockito.Mockito.verify(service).send(existing, "Indezy — Test notification",
            "Web push notifications are working on this browser.", "/profile?tab=notifications");
        org.mockito.Mockito.when(users.findById(1L)).thenReturn(java.util.Optional.of(account(1L, "fr", null)));
        service.sendTest(1L);
        org.mockito.Mockito.when(users.findById(1L)).thenReturn(java.util.Optional.of(account(1L, null, null)));
        service.sendTest(1L);
        org.mockito.Mockito.verify(service, org.mockito.Mockito.times(2)).send(existing, "Indezy — Notification de test",
            "Les notifications push fonctionnent bien sur ce navigateur.", "/profile?tab=notifications");

        // events and setEvents
        dev.swirlit.indezy.model.User user = account(1L, "fr", null);
        org.mockito.Mockito.when(users.findById(1L)).thenReturn(java.util.Optional.of(user));
        java.util.Map<PushEvent, Boolean> changes = new java.util.HashMap<>();
        changes.put(PushEvent.MESSAGES, false);
        changes.put(null, true);
        changes.put(PushEvent.NETWORK, null);
        assertThat(service.setEvents(1L, changes)).containsEntry(PushEvent.MESSAGES, false);
        assertThat(user.getPushEventsOff()).isEqualTo("MESSAGES");
        assertThat(service.setEvents(1L, java.util.Map.of(PushEvent.MESSAGES, true))).containsEntry(PushEvent.MESSAGES, true);
        assertThat(user.getPushEventsOff()).isNull();

        org.mockito.Mockito.when(users.findById(99L)).thenReturn(java.util.Optional.empty());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.events(99L))
            .isInstanceOf(dev.swirlit.indezy.exception.ResourceNotFoundException.class);
    }
}
