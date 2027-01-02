package dev.swirlit.indezy.push;

import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.service.AccountRequestLimiter;
import dev.swirlit.indezy.util.SecurityUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** Web push for the account's browsers: the key to subscribe with, device management, event toggles, and test push. */
@RestController
@Validated
@RequiredArgsConstructor
@Tag(name = "Web push", description = "Notifications pushed to the browsers that accepted them")
public class PushController {

    private final PushService push;
    private AccountRequestLimiter requestLimiter;

    @Autowired(required = false)
    void setRequestLimiter(AccountRequestLimiter limiter) {
        this.requestLimiter = limiter;
    }

    @Operation(summary = "The VAPID public key to subscribe with", description = "Null while web push is not set up")
    @GetMapping("/push/key")
    public PushDtos.Key key() {
        return push.key();
    }

    @Operation(summary = "The events web push tells the account of, each on or off")
    @GetMapping("/push/events")
    public Map<PushEvent, Boolean> events() {
        return push.events(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "Turn web push events on or off", description = "Those not named stay as they are")
    @PutMapping("/push/events")
    public Map<PushEvent, Boolean> setEvents(@RequestBody(required = false) @Size(max = 20) Map<@NotNull PushEvent, @NotNull Boolean> changes,
                                             @org.springframework.web.bind.annotation.RequestParam(required = false) Long version) {
        if (changes == null) {
            throw new IllegalArgumentException("Changes are required");
        }
        return push.setEvents(SecurityUtils.getCurrentUserId(), changes, version);
    }

    @Operation(summary = "List registered browser push subscriptions for the current account")
    @GetMapping({"/push/subscriptions", "/users/push/subscriptions"})
    public List<PushDtos.Device> listSubscriptions() {
        return push.listSubscriptions(SecurityUtils.getCurrentUserId());
    }

    @Operation(summary = "Keep this browser's subscription")
    @PostMapping("/push/subscriptions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void subscribe(@Valid @RequestBody PushDtos.Subscription subscription) {
        push.subscribe(SecurityUtils.getCurrentUserId(), subscription);
    }

    @Operation(summary = "Revoke a registered browser push subscription by ID")
    @DeleteMapping({"/push/subscriptions/{id}", "/users/push/subscriptions/{id}"})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteSubscription(@PathVariable Long id) {
        push.deleteSubscription(SecurityUtils.getCurrentUserId(), id);
    }

    @Operation(summary = "Forget this browser's subscription")
    @PostMapping("/push/subscriptions/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unsubscribe(@Valid @RequestBody PushDtos.Unsubscription request) {
        push.unsubscribe(SecurityUtils.getCurrentUserId(), request.endpoint());
    }

    @Operation(summary = "Send a test push notification to all registered browsers")
    @PostMapping({"/push/test", "/users/push/test"})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void sendTest() {
        Long userId = SecurityUtils.getCurrentUserId();
        if (requestLimiter != null && !requestLimiter.allow("push-test:" + userId)) {
            throw new TooManyRequestsException("Too many test push notifications: try again later", java.time.Duration.ofMinutes(15));
        }
        push.sendTest(userId);
    }
}
