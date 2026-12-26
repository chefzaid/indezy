package dev.swirlit.indezy.model;

import dev.swirlit.indezy.model.enums.SkillLevel;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class UserModelTest {

    @Test
    void handlesNullCollectionsAndSkillDetailsFiltering() {
        User user = new User();
        ReflectionTestUtils.setField(user, "skills", null);
        ReflectionTestUtils.setField(user, "skillDetails", null);
        ReflectionTestUtils.setField(user, "languages", null);

        assertThat(user.getSkills()).isEmpty();
        assertThat(user.getSkillDetails()).isEmpty();
        assertThat(user.getLanguages()).isEmpty();

        user.setSkills(List.of("Java"));
        user.setSkillDetails(null);
        assertThat(user.getSkillDetails()).isEmpty();

        Map<String, SkillDetail> mixed = new HashMap<>();
        mixed.put("Java", new SkillDetail(SkillLevel.EXPERT, 8));
        mixed.put("NullDetail", null);
        mixed.put("EmptyDetail", new SkillDetail());
        mixed.put("UnknownSkill", new SkillDetail(SkillLevel.EXPERT, 5));
        user.setSkillDetails(mixed);
        assertThat(user.getSkillDetails()).containsOnlyKeys("Java");

        user.setSkills(null);
        user.setLanguages(null);
        assertThat(user.getSkills()).isEmpty();
        assertThat(user.getLanguages()).isEmpty();

        Freelance freelance = new Freelance();
        ReflectionTestUtils.setField(freelance, "projects", null);
        ReflectionTestUtils.setField(freelance, "clients", null);
        ReflectionTestUtils.setField(freelance, "contacts", null);
        ReflectionTestUtils.setField(freelance, "sources", null);
        assertThat(freelance.getProjects()).isEmpty();
        assertThat(freelance.getClients()).isEmpty();
        assertThat(freelance.getContacts()).isEmpty();
        assertThat(freelance.getSources()).isEmpty();

        Client client = new Client();
        ReflectionTestUtils.setField(client, "projects", null);
        ReflectionTestUtils.setField(client, "middlemanProjects", null);
        ReflectionTestUtils.setField(client, "contacts", null);
        assertThat(client.getProjects()).isEmpty();
        assertThat(client.getMiddlemanProjects()).isEmpty();
        assertThat(client.getContacts()).isEmpty();

        JobOffer offer = new JobOffer();
        ReflectionTestUtils.setField(offer, "skills", null);
        assertThat(offer.getSkills()).isEmpty();
        JobOffer incoming = new JobOffer();
        incoming.setSkills(List.of("Java"));
        offer.updateFrom(incoming);
        assertThat(offer.getSkills()).containsExactly("Java");
        offer.setSkills(null);
        assertThat(offer.getSkills()).isEmpty();

        NetworkFile f = new NetworkFile();
        assertThat(f.isAttached()).isFalse();
        f.setPostId(1L);
        assertThat(f.isAttached()).isTrue();
        f.setPostId(null);
        f.setMessageId(2L);
        assertThat(f.isAttached()).isTrue();
        f.setMessageId(null);
        f.setHeldId(3L);
        assertThat(f.isAttached()).isTrue();
        f.setHeldId(null);
        f.setDraftId(4L);
        assertThat(f.isAttached()).isTrue();
    }

    @Test
    void coversBatch22aModelNullCollectionsPrePersistAndEnumBranches() {
        Quote quote = new Quote();
        ReflectionTestUtils.setField(quote, "lines", null);
        assertThat(quote.getLines()).isEmpty();
        quote.setLines(null);
        assertThat(quote.getLines()).isEmpty();

        NetworkPost post = new NetworkPost();
        ReflectionTestUtils.setField(post, "tags", null);
        assertThat(post.getTags()).isEmpty();
        post.setTags(null);
        assertThat(post.getTags()).isEmpty();

        Webhook webhook = new Webhook();
        webhook.setEvents(java.util.Set.of());
        assertThat(webhook.getEvents()).isEmpty();

        MissionLogEntry logEntry = new MissionLogEntry();
        ReflectionTestUtils.setField(logEntry, "impactTags", null);
        assertThat(logEntry.getImpactTags()).isEmpty();
        logEntry.setImpactTags(null);
        assertThat(logEntry.getImpactTags()).isEmpty();

        Source source = new Source();
        ReflectionTestUtils.setField(source, "projects", null);
        assertThat(source.getProjects()).isEmpty();
        source.setProjects(null);
        assertThat(source.getProjects()).isEmpty();

        ActivityReport report = new ActivityReport();
        ReflectionTestUtils.setField(report, "days", null);
        assertThat(report.getDays()).isEmpty();
        report.setDays(null);
        assertThat(report.getDays()).isEmpty();

        CompanyWatch watch = new CompanyWatch();
        watch.setKind(null);
        watch.setCreatedAt(null);
        watch.onCreate();
        assertThat(watch.getCreatedAt()).isNotNull();
        assertThat(watch.getKind()).isEqualTo(dev.swirlit.indezy.model.enums.NetworkReviewKind.CLIENT);
        watch.onCreate();

        NetworkMeetup meetup = new NetworkMeetup();
        meetup.setTags(null);
        assertThat(meetup.tagList()).isEmpty();
        meetup.setTags("   ");
        assertThat(meetup.tagList()).isEmpty();
        meetup.setTags("java, ,spring");
        assertThat(meetup.tagList()).containsExactly("java", "spring");

        Project forfaitNoEnd = new Project();
        forfaitNoEnd.setPricingKind(dev.swirlit.indezy.model.enums.OfferPricingKind.FORFAIT);
        forfaitNoEnd.setFixedBudget(20000);
        forfaitNoEnd.setStartDate(java.time.LocalDate.of(2026, 1, 1));
        assertThat(forfaitNoEnd.missionValueFrom(java.time.LocalDate.of(2026, 6, 1))).isEqualTo(20000.0);
        forfaitNoEnd.setClientDailyRate(0);
        forfaitNoEnd.setDailyRate(500);
        assertThat(forfaitNoEnd.getMarginPercentage()).isNull();

        assertThat(dev.swirlit.indezy.model.enums.ActivityDayPeriod.MORNING.other())
            .isEqualTo(dev.swirlit.indezy.model.enums.ActivityDayPeriod.AFTERNOON);
        assertThat(dev.swirlit.indezy.model.enums.ActivityDayPeriod.AFTERNOON.other())
            .isEqualTo(dev.swirlit.indezy.model.enums.ActivityDayPeriod.MORNING);

        for (dev.swirlit.indezy.model.enums.LegalForm form : dev.swirlit.indezy.model.enums.LegalForm.values()) {
            boolean expected = form == dev.swirlit.indezy.model.enums.LegalForm.EURL ||
                form == dev.swirlit.indezy.model.enums.LegalForm.SASU ||
                form == dev.swirlit.indezy.model.enums.LegalForm.SARL ||
                form == dev.swirlit.indezy.model.enums.LegalForm.SAS;
            assertThat(form.isCompany()).isEqualTo(expected);
        }

        assertThat(dev.swirlit.indezy.model.enums.OfferLeftOutSite.INDEED.freelanceSearchUrl("   ", "   "))
            .doesNotContain("&q=").doesNotContain("&l=");
    }

    @Test
    void coversBatch25bSingleBranchModelsAndEnums() {
        ActivityDay fullDay = new ActivityDay(java.time.LocalDate.of(2026, 11, 2),
            dev.swirlit.indezy.model.enums.ActivityDayType.ONSITE, false);
        ActivityDay halfDay = new ActivityDay(java.time.LocalDate.of(2026, 11, 2),
            dev.swirlit.indezy.model.enums.ActivityDayType.REMOTE, true,
            dev.swirlit.indezy.model.enums.ActivityDayPeriod.MORNING);
        assertThat(ActivityDay.IN_ORDER.compare(fullDay, halfDay)).isNegative();

        Map<dev.swirlit.indezy.model.enums.BodyBlock, BlockStyle> withNullKey = new HashMap<>();
        withNullKey.put(null, BlockStyle.USUAL);
        assertThat(BlockStyle.normalize(withNullKey)).isEmpty();

        Invoice invoice = new Invoice();
        ReflectionTestUtils.setField(invoice, "lines", null);
        assertThat(invoice.getLines()).isEmpty();

        JobOfferState state = new JobOfferState();
        state.setNote("   ");
        assertThat(state.getNote()).isNull();

        NetworkLike like = new NetworkLike();
        like.setReaction(null);
        assertThat(like.reactionOrLike()).isEqualTo(dev.swirlit.indezy.model.enums.NetworkReaction.LIKE);

        Season season = new Season();
        season.setStartDate(null);
        assertThat(season.isActiveOn(java.time.LocalDate.of(2026, 6, 1))).isFalse();
        season.setStartDate(java.time.LocalDate.of(2026, 6, 10));
        assertThat(season.isActiveOn(java.time.LocalDate.of(2026, 6, 1))).isFalse();
        season.setEndDate(java.time.LocalDate.of(2026, 6, 20));
        assertThat(season.isActiveOn(java.time.LocalDate.of(2026, 6, 25))).isFalse();
        season.setClosed(true);
        assertThat(season.isActiveOn(java.time.LocalDate.of(2026, 6, 15))).isFalse();

        TemplateStep step = new TemplateStep();
        step.setChecklist("   ");
        assertThat(step.checklistItems()).isEmpty();

        assertThat(dev.swirlit.indezy.model.enums.ExpenseTreatment.of(dev.swirlit.indezy.model.enums.LegalForm.OTHER))
            .isEqualTo(dev.swirlit.indezy.model.enums.ExpenseTreatment.RECORDED);

        JobOffer untitled = new JobOffer();
        untitled.setTitle(null);
        untitled.setDescription("Mission Java");
        assertThat(dev.swirlit.indezy.model.enums.OfferDealBreaker.of(untitled, null)).isEmpty();
    }
}
