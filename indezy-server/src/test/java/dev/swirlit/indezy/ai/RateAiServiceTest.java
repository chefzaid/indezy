package dev.swirlit.indezy.ai;

import dev.swirlit.indezy.dto.OfferRateMarketDto;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.WorkMode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RateAiServiceTest {

    @Test
    void keepsTheRateSensibleAndItsRangeAroundIt() {
        RateAiService.Suggestion wild = RateAiService.clean(new RateAiService.Answer(9_000, 50, 0, Arrays.asList("A", null, " ", "B", "C", "D")), 650);
        assertThat(wild.rate()).isEqualTo(3_000);
        assertThat(wild.low()).isEqualTo(100);
        assertThat(wild.high()).isEqualTo(3_000);
        assertThat(wild.reasons()).containsExactly("A", "B", "C");
        assertThat(wild.marketMedian()).isEqualTo(650);

        RateAiService.Suggestion inverted = RateAiService.clean(new RateAiService.Answer(600, 700, 500, null), 0);
        assertThat(inverted.low()).isEqualTo(600);
        assertThat(inverted.high()).isEqualTo(600);
        assertThat(inverted.reasons()).isEmpty();
    }

    @Test
    void tellsTheMissionTheProfileAndTheMarket() {
        User user = new User();
        user.setSkills(new ArrayList<>(List.of("Kafka")));
        user.setTargetDailyRate(680);
        user.setCity("Lyon");
        String context = RateAiService.context(new RateAiService.Mission("Lead Kafka", "Kafka, Java", WorkMode.HYBRID, 8, "Paris", null,
            "Flux temps réel"), user, new OfferRateMarketDto(0, 640, 12, "Kafka", null), DocumentLanguage.EN);
        assertThat(context).contains("Answer in English", "Role: Lead Kafka", "HYBRID, 8 remote days a month", "Duration: unknown",
            "Flux temps réel", "Skills: Kafka", "Target daily rate: 680 EUR", "Lives in: Lyon", "naming Kafka first is 640 EUR over 12 offers");
        assertThat(RateAiService.context(new RateAiService.Mission(null, null, null, null, null, null, null), null, null, DocumentLanguage.FR))
            .contains("Answer in French", "Work mode: unknown").doesNotContain("<profile>", "Market:");
    }

    @Test
    void suggestsRateWithMarketMedianBlankStackSkillDetailsAndCleanBounds() {
        AiService ai = org.mockito.Mockito.mock(AiService.class);
        dev.swirlit.indezy.repository.UserRepository users = org.mockito.Mockito.mock(dev.swirlit.indezy.repository.UserRepository.class);
        dev.swirlit.indezy.service.OfferRateBenchmarkService market =
            org.mockito.Mockito.mock(dev.swirlit.indezy.service.OfferRateBenchmarkService.class);
        RateAiService service = new RateAiService(ai, dev.swirlit.indezy.service.Transactions.inline(), users, market);

        User user = new User();
        user.setSkills(new ArrayList<>(List.of("Java", "Spring", "Kafka")));
        user.setSkillDetails(java.util.Map.of(
            "Java", new dev.swirlit.indezy.model.SkillDetail(dev.swirlit.indezy.model.enums.SkillLevel.EXPERT, 10),
            "Spring", new dev.swirlit.indezy.model.SkillDetail(dev.swirlit.indezy.model.enums.SkillLevel.ADVANCED, null)));
        user.setTargetDailyRate(null);
        org.mockito.Mockito.when(users.findById(1L)).thenReturn(java.util.Optional.of(user));
        org.mockito.Mockito.when(market.compare(1, 1, null, "Java"))
            .thenReturn(new OfferRateMarketDto(0, 650, 20, "Java", null));
        org.mockito.Mockito.when(ai.structured(org.mockito.ArgumentMatchers.eq(1L), org.mockito.ArgumentMatchers.eq(AiFeature.RATE),
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(RateAiService.Answer.class),
            org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.any()))
            .thenReturn(new RateAiService.Answer(680, 0, 720, List.of("10 years Java")));

        RateAiService.Mission mission = new RateAiService.Mission("Lead", "Java, Spring", WorkMode.REMOTE, null, "Paris", 6, "Desc");
        assertThat(mission.toString()).contains("REMOTE").doesNotContain("Desc");

        RateAiService.Suggestion withMarket = service.suggest(1L, mission, DocumentLanguage.FR);
        assertThat(withMarket.marketMedian()).isEqualTo(650);
        assertThat(withMarket.low()).isEqualTo(680);
        assertThat(withMarket.high()).isEqualTo(720);

        // Blank techStack skips market lookup -> marketMedian == 0
        RateAiService.Mission noStack = new RateAiService.Mission("Lead", "   ", WorkMode.HYBRID, 4, "Lyon", 3, null);
        RateAiService.Suggestion withoutMarket = service.suggest(1L, noStack, DocumentLanguage.EN);
        assertThat(withoutMarket.marketMedian()).isZero();
    }
}
