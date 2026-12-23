package dev.swirlit.indezy.config;

import dev.swirlit.indezy.util.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.util.UrlPathHelper;

import dev.swirlit.indezy.model.enums.ApiTokenScope;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Keeps personal API tokens read-only: they read the workspace (GET), never write, and never reach the account, its
 * sessions and tokens, sign-in, the admin console or the member network, whose members and posts are not the workspace's. A token with scopes reads only the paths of those scopes
 * ({@link ApiTokenScope}); a path of no scope needs a token without any.
 */
@Configuration
public class ApiTokenScopeInterceptor implements HandlerInterceptor, WebMvcConfigurer {

    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD");
    private static final List<String> ACCOUNT_PATHS = List.of("/users", "/admin", "/auth", "/network", "/ai", "/support", "/push", "/actuator");

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!SecurityUtils.isApiTokenRequest()) {
            return true;
        }
        String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        if (!READ_METHODS.contains(request.getMethod())) {
            throw new AccessDeniedException("API tokens only read workspace data");
        }
        Set<String> scopes = SecurityUtils.apiTokenScopes();
        Optional<ApiTokenScope> needed = ApiTokenScope.of(path);
        boolean account = ACCOUNT_PATHS.stream().anyMatch(prefix -> path.equals(prefix) || path.startsWith(prefix + "/"));
        // Read-only /users/... profile or booking-page endpoints are reachable ONLY when explicitly granted their scope.
        boolean scopedUserPathAllowed = account && !scopes.isEmpty() && needed.isPresent() &&
            (needed.get() == ApiTokenScope.PROFILE || needed.get() == ApiTokenScope.BOOKINGS) &&
            scopes.contains(needed.get().name());
        if (account && !scopedUserPathAllowed) {
            throw new AccessDeniedException("API tokens only read workspace data");
        }
        if (!scopes.isEmpty()) {
            if (needed.isEmpty() || !scopes.contains(needed.get().name())) {
                throw new AccessDeniedException("This API token does not read " + needed.map(Enum::name).orElse("this path"));
            }
        }
        return true;
    }
}
