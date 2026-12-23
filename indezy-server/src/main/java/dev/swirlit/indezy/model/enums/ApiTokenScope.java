package dev.swirlit.indezy.model.enums;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * What an API token may read, by the API paths of each part of the workspace. A token without scopes reads all
 * non-account workspace endpoints; scoped tokens only read the paths of their granted scopes.
 */
public enum ApiTokenScope {
    /** A mission's activity reports and purchase orders, before the opportunity they belong to. */
    MISSIONS(Pattern.compile("^/projects/[^/]+/(activity-reports|purchase-orders)(/.*)?$"), "/purchase-orders"),
    OPPORTUNITIES(null, "/projects", "/interview-steps", "/seasons"),
    CONTACTS(null, "/clients", "/contacts", "/sources"),
    INVOICES(null, "/invoices", "/quotes", "/expenses"),
    DOCUMENTS(null, "/compliance-documents", "/compliance-packs", "/trainings"),
    OFFERS(null, "/offers"),
    BOOKINGS(null, "/bookings", "/users/booking-page"),
    TEMPLATES(null, "/email-templates", "/pipeline-templates"),
    PROFILE(null, "/users/profile", "/users/experiences", "/users/educations", "/users/cv-profiles", "/users/cv", "/testimonials"),
    EXTENSION(null, "/application-profile");

    private final Pattern pattern;
    private final List<String> prefixes;

    ApiTokenScope(Pattern pattern, String... prefixes) {
        this.pattern = pattern;
        this.prefixes = List.of(prefixes);
    }

    /** The scope a path (below the context path) belongs to, the most specific first; none for a path of no scope. */
    public static Optional<ApiTokenScope> of(String path) {
        for (ApiTokenScope scope : values()) {
            if (scope.pattern != null && scope.pattern.matcher(path).matches() ||
                scope.prefixes.stream().anyMatch(prefix -> path.equals(prefix) || path.startsWith(prefix + "/"))) {
                return Optional.of(scope);
            }
        }
        return Optional.empty();
    }
}
