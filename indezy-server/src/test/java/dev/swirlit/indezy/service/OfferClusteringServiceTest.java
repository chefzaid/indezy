package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.JobOffer;
import dev.swirlit.indezy.model.enums.OfferPricingKind;
import dev.swirlit.indezy.model.enums.OfferSite;
import dev.swirlit.indezy.model.enums.WorkMode;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class OfferClusteringServiceTest {

    private JobOffer offer(long id, String company, String title, String description, String dept, WorkMode mode) {
        JobOffer o = new JobOffer();
        o.setId(id);
        o.setSite(OfferSite.FREE_WORK);
        o.setCompany(company);
        o.setTitle(title);
        o.setDescription(description);
        o.setDepartmentCode(dept);
        o.setWorkMode(mode);
        o.setPricingKind(OfferPricingKind.REGIE);
        return o;
    }

    @Test
    void clustersOffersFromDistinctEsnsWithHighSkillAndTextOverlap() {
        String bodyA = "Nous recherchons un Architecte Java Spring Boot Kubernetes pour la refonte de la plateforme bancaire " +
            "d'un grand compte à La Défense. Vous interviendrez sur les microservices Kafka, PostgreSQL, CI/CD GitLab et l'observabilité OpenTelemetry.";
        String bodyB = "Pour notre client grand compte bancaire à La Défense, nous cherchons un Architecte Java Spring Boot Kubernetes " +
            "sur la refonte plateforme microservices Kafka, PostgreSQL, CI/CD GitLab et observabilité OpenTelemetry.";
        Set<String> skills = Set.of("java", "spring boot", "kubernetes", "kafka", "postgresql");

        JobOffer a = offer(1L, "ESN Alpha", "Architecte Java Spring Boot Kubernetes", bodyA, "92", WorkMode.HYBRID);
        JobOffer b = offer(2L, "ESN Beta", "Architecte Java / Spring Boot / Kubernetes", bodyB, "92", WorkMode.HYBRID);

        var ca = new OfferClusteringService.Candidate(a, skills,
            OfferClusteringService.tokenSet(a.getTitle(), a.getDescription()),
            OfferClusteringService.trigramSet(a.getTitle() + " " + a.getDescription()),
            OfferClusteringService.bucketKey(a));
        var cb = new OfferClusteringService.Candidate(b, skills,
            OfferClusteringService.tokenSet(b.getTitle(), b.getDescription()),
            OfferClusteringService.trigramSet(b.getTitle() + " " + b.getDescription()),
            OfferClusteringService.bucketKey(b));

        assertThat(ca.bucket()).isEqualTo("REGIE|DEPT:92");
        assertThat(OfferClusteringService.areSimilar(ca, cb)).isTrue();
    }

    @Test
    void neverClustersSamePublisherOrDifferentSkills() {
        String body = "Nous recherchons un Architecte Java Spring Boot Kubernetes pour la refonte de la plateforme bancaire " +
            "d'un grand compte à La Défense. Vous interviendrez sur les microservices Kafka, PostgreSQL et CI/CD GitLab.";
        Set<String> javaSkills = Set.of("java", "spring boot", "kubernetes", "kafka");
        Set<String> reactSkills = Set.of("react", "typescript", "nextjs", "graphql");

        JobOffer a = offer(1L, "ESN Alpha", "Architecte Java", body, "92", WorkMode.HYBRID);
        JobOffer samePub = offer(2L, "ESN Alpha", "Architecte Java", body, "92", WorkMode.HYBRID);
        JobOffer diffSkills = offer(3L, "ESN Gamma", "Lead Frontend React", body, "92", WorkMode.HYBRID);

        var ca = new OfferClusteringService.Candidate(a, javaSkills,
            OfferClusteringService.tokenSet(a.getTitle(), a.getDescription()),
            OfferClusteringService.trigramSet(a.getTitle() + " " + a.getDescription()),
            OfferClusteringService.bucketKey(a));
        var csame = new OfferClusteringService.Candidate(samePub, javaSkills,
            OfferClusteringService.tokenSet(samePub.getTitle(), samePub.getDescription()),
            OfferClusteringService.trigramSet(samePub.getTitle() + " " + samePub.getDescription()),
            OfferClusteringService.bucketKey(samePub));
        var cdiff = new OfferClusteringService.Candidate(diffSkills, reactSkills,
            OfferClusteringService.tokenSet(diffSkills.getTitle(), diffSkills.getDescription()),
            OfferClusteringService.trigramSet(diffSkills.getTitle() + " " + diffSkills.getDescription()),
            OfferClusteringService.bucketKey(diffSkills));

        assertThat(OfferClusteringService.areSimilar(ca, csame)).isFalse();
        assertThat(OfferClusteringService.areSimilar(ca, cdiff)).isFalse();
    }

    @Test
    void bucketsRemoteSeparatelyFromOnSiteDepartments() {
        JobOffer remote = offer(1L, "ESN A", "Dev", "x".repeat(150), "75", WorkMode.REMOTE);
        JobOffer paris = offer(2L, "ESN B", "Dev", "x".repeat(150), "75", WorkMode.HYBRID);
        assertThat(OfferClusteringService.bucketKey(remote)).isEqualTo("REGIE|REMOTE");
        assertThat(OfferClusteringService.bucketKey(paris)).isEqualTo("REGIE|DEPT:75");
    }
}
