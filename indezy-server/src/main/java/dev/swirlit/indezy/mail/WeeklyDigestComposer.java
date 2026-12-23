package dev.swirlit.indezy.mail;

import dev.swirlit.indezy.util.Plural;
import dev.swirlit.indezy.dto.DashboardStatsDto;
import dev.swirlit.indezy.dto.NetworkDtos;
import dev.swirlit.indezy.dto.OfferDto;
import dev.swirlit.indezy.model.enums.DigestSection;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static dev.swirlit.indezy.mail.SavedSearchEmailComposer.escape;

/**
 * Writes the weekly digest, in HTML and plain text, in the account's language: where the pipeline stands, the week's
 * interviews, the overdue invoices, the follow-ups due, the opportunities gone quiet, the missions ending and the new offers matching the
 * profile. Sections with nothing to say are left out. It carries a one-click unsubscribe (RFC 8058) and no tracking.
 */
@Component
public class WeeklyDigestComposer {

    public static final int ITEMS = 5;
    private static final String ACCENT = "#4F46E5";
    private static final String MUTED = "#6B7280";

    private final MailProperties properties;

    public WeeklyDigestComposer(MailProperties properties) {
        this.properties = properties;
    }

    /** This week's goal against the bench, copied out of the dashboard's: none while the bench is far. */
    public record Bench(boolean betweenMissions, long weeksLeft, long weeklyGoal, long activeOpportunities) {

        static Bench of(DashboardStatsDto.BenchPlan plan) {
            return plan == null ? null : new Bench(plan.getProjectId() == null, plan.getWeeksLeft(), plan.getWeeklyGoal(),
                plan.getActiveOpportunities());
        }
    }

    /** What the dashboard says of the week, copied out of it. */
    public record Week(Map<String, Long> projectsByStatus, List<DashboardStatsDto.UpcomingInterview> interviews,
                       List<DashboardStatsDto.FollowUpDue> followUps, List<DashboardStatsDto.StaleOpportunity> stale,
                       List<DashboardStatsDto.MissionEndingSoon> ending, List<DashboardStatsDto.OverdueInvoice> overdueInvoices,
                       Bench bench) {

        public Week {
            projectsByStatus = Map.copyOf(projectsByStatus);
            interviews = List.copyOf(interviews);
            followUps = List.copyOf(followUps);
            stale = List.copyOf(stale);
            ending = List.copyOf(ending);
            overdueInvoices = List.copyOf(overdueInvoices);
        }

        public static Week of(DashboardStatsDto stats) {
            return new Week(stats.getProjectsByStatus() == null ? Map.of() : stats.getProjectsByStatus(), orNone(stats.getUpcomingInterviews()),
                orNone(stats.getFollowUpsDue()), orNone(stats.getStaleOpportunities()), orNone(stats.getMissionsEndingSoon()),
                orNone(stats.getOverdueInvoices()), Bench.of(stats.getBenchPlan()));
        }

        /** This week with only the sections kept; the offers are chosen apart, as they are searched for. */
        public Week only(Set<DigestSection> kept) {
            return new Week(kept.contains(DigestSection.PIPELINE) ? projectsByStatus : Map.of(),
                kept.contains(DigestSection.INTERVIEWS) ? interviews : List.of(),
                kept.contains(DigestSection.FOLLOW_UPS) ? followUps : List.of(),
                kept.contains(DigestSection.QUIET_OPPORTUNITIES) ? stale : List.of(),
                kept.contains(DigestSection.MISSIONS_ENDING) ? ending : List.of(),
                kept.contains(DigestSection.OVERDUE_INVOICES) ? overdueInvoices : List.of(),
                kept.contains(DigestSection.MISSIONS_ENDING) ? bench : null);
        }

        /** Opportunities in the pipeline: first contact, interviewing or with an offer. */
        long open() {
            return projectsByStatus.getOrDefault("CONTACT", 0L) + projectsByStatus.getOrDefault("INTERVIEW", 0L) +
                projectsByStatus.getOrDefault("OFFER", 0L);
        }

        private static <T> List<T> orNone(List<T> items) {
            return items == null ? List.of() : items;
        }
    }

    /** One account's week: its dashboard, the matching offers found in the last 7 days and how many there are. */
    public record Digest(Long userId, String firstName, String recipient, DocumentLanguage language, String token, LocalDate week,
                         Week stats, List<OfferDto> offers, long offersFound, List<NetworkDtos.DigestPost> networkPosts,
                         NetworkDtos.NetworkWeek network) {

        public Digest {
            offers = List.copyOf(offers);
            networkPosts = List.copyOf(networkPosts);
            network = network == null ? NetworkDtos.NetworkWeek.NONE : network;
        }

        /** Whether it has anything to say: a digest of an empty week is not sent. */
        public boolean isEmpty() {
            return stats.interviews().isEmpty() && stats.followUps().isEmpty() && stats.stale().isEmpty() && stats.ending().isEmpty() &&
                stats.bench() == null &&
                stats.overdueInvoices().isEmpty() && offersFound == 0 && stats.open() == 0 && networkPosts.isEmpty() &&
                network.isEmpty();
        }

        @Override
        public String toString() {
            return "Digest[" + userId + ", " + week + "]";
        }
    }

    public Email compose(Digest digest) {
        return render(digest, false, "weekly-digest/" + digest.userId() + "/" + digest.week());
    }

    /** Composes a test digest (adding a confirmation line when the week is quiet) with its own idempotency key. */
    public Email composeTest(Digest digest, String key) {
        return render(digest, true, key);
    }

    private Email render(Digest digest, boolean test, String key) {
        DocumentLanguage language = digest.language();
        DateTimeFormatter day = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(language.locale());
        DateTimeFormatter moment = DateTimeFormatter.ofPattern(language == DocumentLanguage.EN ? "EEE d MMM, HH:mm" : "EEE d MMM, HH'h'mm",
            language.locale());
        String heading = WeeklyDigestLabel.HEADING.format(language, digest.firstName());
        StringBuilder html = new StringBuilder("<h1 style=\"font-size:20px;margin:0 0 16px\">").append(escape(heading)).append("</h1>");
        StringBuilder text = new StringBuilder(heading).append("\n\n");
        Week stats = digest.stats();
        if (test && digest.isEmpty()) {
            String note = WeeklyDigestLabel.TEST_EMPTY.in(language);
            html.append("<p style=\"margin:0 0 16px\">").append(escape(note)).append("</p>");
            text.append(note).append("\n\n");
        }

        Map<String, Long> status = stats.projectsByStatus();
        if (stats.open() > 0) {
            section(html, text, WeeklyDigestLabel.PIPELINE.in(language), List.of(WeeklyDigestLabel.PIPELINE_LINE.format(language,
                Plural.count(language, stats.open(), "opportunité", "opportunités", "open opportunity", "open opportunities"),
                status.getOrDefault("CONTACT", 0L), Plural.count(language, status.getOrDefault("INTERVIEW", 0L), "entretien", "entretiens", "", ""),
                Plural.count(language, status.getOrDefault("OFFER", 0L), "offre", "offres", "", ""))), item -> null);
        }
        java.time.format.DateTimeFormatter remindedOn = java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.LONG).withLocale(language.locale());
        NumberFormat euros = NumberFormat.getCurrencyInstance(language.locale());
        euros.setCurrency(Currency.getInstance("EUR"));
        section(html, text, WeeklyDigestLabel.OVERDUE.in(language), stats.overdueInvoices().stream().limit(ITEMS)
            .map(invoice -> WeeklyDigestLabel.OVERDUE_LINE.format(language, invoice.getNumber(), invoice.getClientName(),
                euros.format(invoice.getTotal()), Plural.days(language, invoice.getDaysLate())) + (invoice.getRemindedOn() == null ? "" :
                WeeklyDigestLabel.REMINDED_ON.format(language, invoice.getRemindedOn().format(remindedOn)))).toList(), line -> properties.appUrl() + "/invoices");
        section(html, text, WeeklyDigestLabel.INTERVIEWS.in(language), stats.interviews().stream().limit(ITEMS)
            .map(interview -> interview.getDate().format(moment) + " · " + interview.getTitle() + " · " + who(interview.getRole(),
                interview.getClientName())).toList(), item -> null);
        section(html, text, WeeklyDigestLabel.FOLLOW_UPS.in(language), stats.followUps().stream().limit(ITEMS)
            .map(followUp -> WeeklyDigestLabel.FOLLOW_UP_LINE.format(language, who(followUp.getName(), followUp.getClientName()),
                Plural.days(language, followUp.getDaysWaiting()))).toList(), item -> null);
        section(html, text, WeeklyDigestLabel.STALE.in(language), stats.stale().stream().limit(ITEMS)
            .map(stale -> WeeklyDigestLabel.STALE_LINE.format(language, who(stale.getRole(), stale.getClientName()),
                Plural.days(language, stale.getDaysSinceActivity()))).toList(), item -> null);
        Bench bench = stats.bench();
        if (bench != null) {
            String add = Plural.count(language, bench.weeklyGoal(), "opportunité", "opportunités", "opportunity", "opportunities");
            String goal = bench.betweenMissions() ? WeeklyDigestLabel.BENCH_BETWEEN.format(language, add, bench.activeOpportunities()) :
                bench.weeksLeft() == 0 ? WeeklyDigestLabel.BENCH_ENDS_NOW.format(language, add, bench.activeOpportunities()) :
                WeeklyDigestLabel.BENCH_ENDS.format(language, Plural.count(language, bench.weeksLeft(), "semaine", "semaines", "week", "weeks"),
                    add, bench.activeOpportunities());
            section(html, text, WeeklyDigestLabel.BENCH.in(language), List.of(goal), line -> properties.appUrl() + "/dashboard");
        }
        section(html, text, WeeklyDigestLabel.ENDING.in(language), stats.ending().stream().limit(ITEMS)
            .map(ending -> WeeklyDigestLabel.ENDING_LINE.format(language, who(ending.getRole(), ending.getClientName()),
                ending.getEndDate().format(day))).toList(), item -> null);
        if (digest.offersFound() > 0) {
            String title = digest.offersFound() == 1 ? WeeklyDigestLabel.OFFERS_ONE.in(language) :
                WeeklyDigestLabel.OFFERS_MANY.format(language, digest.offersFound());
            List<OfferDto> offers = digest.offers().stream().limit(ITEMS).toList();
            section(html, text, title, offers.stream().map(offer -> offer.title() + offerFacts(offer, language)).toList(),
                line -> properties.appUrl() + "/offers/" + offers.get(line).id());
            long more = digest.offersFound() - offers.size();
            if (more > 0) {
                html.append("<p style=\"color:").append(MUTED).append(";margin:0 0 16px\">")
                    .append(escape(WeeklyDigestLabel.MORE.format(language, more))).append("</p>");
                text.append(WeeklyDigestLabel.MORE.format(language, more)).append("\n\n");
            }
        }

        List<NetworkDtos.DigestPost> popular = digest.networkPosts();
        section(html, text, WeeklyDigestLabel.NETWORK.in(language), popular.stream()
            .map(post -> WeeklyDigestLabel.NETWORK_LINE.format(language, post.tag(), post.author(), post.excerpt(),
                language == DocumentLanguage.EN ? Plural.count(language, post.likes(), "", "", "like", "likes") : post.likes())).toList(),
            line -> properties.appUrl() + "/network/tags/" + URLEncoder.encode(popular.get(line).tag(), StandardCharsets.UTF_8));

        network(html, text, digest.network(), language);

        String app = properties.appUrl() + "/dashboard";
        html.append("<p style=\"margin:24px 0\"><a href=\"").append(escape(app)).append("\" style=\"color:").append(ACCENT).append("\">")
            .append(escape(WeeklyDigestLabel.OPEN.in(language))).append("</a></p>");
        text.append(WeeklyDigestLabel.OPEN.in(language)).append(": ").append(app).append("\n\n");
        String settings = properties.appUrl() + "/profile?tab=notifications";
        String unsubscribePage = properties.appUrl() + "/emails/unsubscribe/weekly-digest#" + digest.token();
        html.append("<p style=\"color:").append(MUTED).append(";font-size:12px;border-top:1px solid #E5E7EB;padding-top:16px\">")
            .append(escape(WeeklyDigestLabel.WHY.in(language))).append("<br><a href=\"").append(escape(settings)).append("\" style=\"color:")
            .append(MUTED).append("\">").append(escape(WeeklyDigestLabel.CHANGE.in(language))).append("</a> · <a href=\"")
            .append(escape(unsubscribePage)).append("\" style=\"color:").append(MUTED).append("\">")
            .append(escape(WeeklyDigestLabel.UNSUBSCRIBE.in(language))).append("</a></p>");
        text.append("--\n").append(WeeklyDigestLabel.WHY.in(language)).append('\n').append(WeeklyDigestLabel.CHANGE.in(language))
            .append(": ").append(settings).append('\n').append(WeeklyDigestLabel.UNSUBSCRIBE.in(language)).append(": ")
            .append(unsubscribePage).append('\n');

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("List-Unsubscribe", "<" + properties.appUrl() + "/api/public/weekly-digest/unsubscribe/" + digest.token() + ">");
        headers.put("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
        return new Email(digest.recipient(), WeeklyDigestLabel.SUBJECT.format(language, digest.week().format(day)),
            EmailHtml.document(SavedSearchEmailComposer.page(html), language), text.toString(), headers, key);
    }

    /** The member network's sections: the posts of the members followed, the missions matching the card, the week's activity. */
    private void network(StringBuilder html, StringBuilder text, NetworkDtos.NetworkWeek week, DocumentLanguage language) {
        List<NetworkDtos.DigestLine> followed = week.followed();
        section(html, text, WeeklyDigestLabel.NETWORK_FOLLOWED.in(language), followed.stream()
            .map(line -> WeeklyDigestLabel.NETWORK_FOLLOWED_LINE.format(language, line.author(), line.excerpt(),
                Plural.count(language, line.reactions(), "réaction", "réactions", "reaction", "reactions"))).toList(),
            index -> properties.appUrl() + "/network/posts/" + followed.get(index).postId());
        List<NetworkDtos.DigestLine> missions = week.missions();
        section(html, text, WeeklyDigestLabel.NETWORK_MISSIONS.in(language), missions.stream()
            .map(line -> WeeklyDigestLabel.NETWORK_MISSION_LINE.format(language, line.author(), line.excerpt())).toList(),
            index -> properties.appUrl() + "/network/posts/" + missions.get(index).postId());
        List<String> activity = new ArrayList<>();
        if (week.newFollowers() > 0) {
            activity.add(week.newFollowers() == 1 ? WeeklyDigestLabel.FOLLOWERS_ONE.format(language, String.join(", ", week.followerNames())) :
                WeeklyDigestLabel.FOLLOWERS_MANY.format(language, week.newFollowers(), String.join(", ", week.followerNames())));
        }
        if (week.viewers() > 0) {
            activity.add(week.viewers() == 1 ? WeeklyDigestLabel.VIEWERS_ONE.in(language) : WeeklyDigestLabel.VIEWERS_MANY.format(language, week.viewers()));
        }
        String page = week.handle() == null ? null : properties.appUrl() + "/m/" + week.handle();
        section(html, text, WeeklyDigestLabel.NETWORK_ACTIVITY.in(language), activity, index -> page);
    }

    private static String who(String what, String client) {
        return client == null || client.isBlank() ? what : what + " (" + client + ")";
    }

    private static String offerFacts(OfferDto offer, DocumentLanguage language) {
        List<String> facts = SavedSearchEmailComposer.facts(offer, language);
        return facts.isEmpty() ? "" : " · " + String.join(" · ", facts);
    }

    /** A titled list; {@code links} gives the address of a line by its index, or null for none. */
    private static void section(StringBuilder html, StringBuilder text, String title, List<String> lines, Function<Integer, String> links) {
        if (lines.isEmpty()) {
            return;
        }
        html.append("<h2 style=\"font-size:16px;margin:24px 0 8px\">").append(escape(title)).append("</h2><ul style=\"margin:0;padding-left:20px\">");
        text.append(title).append('\n');
        List<String> plain = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String link = links.apply(i);
            html.append("<li style=\"margin:0 0 6px\">");
            if (link == null) {
                html.append(escape(lines.get(i)));
            } else {
                html.append("<a href=\"").append(escape(link)).append("\" style=\"color:").append(ACCENT).append("\">")
                    .append(escape(lines.get(i))).append("</a>");
            }
            html.append("</li>");
            plain.add("- " + lines.get(i) + (link == null ? "" : "\n  " + link));
        }
        html.append("</ul>");
        text.append(String.join("\n", plain)).append("\n\n");
    }
}
