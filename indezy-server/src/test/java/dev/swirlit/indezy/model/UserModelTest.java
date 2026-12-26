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
}
