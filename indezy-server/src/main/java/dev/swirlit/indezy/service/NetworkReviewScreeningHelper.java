package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.NetworkReviewRepository;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Review eligibility checks, spam/PII screening, and entity population extracted from {@link NetworkReviewService}.
 */
final class NetworkReviewScreeningHelper {

    private NetworkReviewScreeningHelper() {
    }

    record ScreenedContent(String text, String pros, String cons, String advice, Set<NetworkReviewFilter.Reason> reasons) {
    }

    record ReviewMetadata(Long userId, Client client, String companyKey, NetworkReviewKind kind,
                          boolean verifiedBilling, boolean verifiedSiret) {
    }

    static void validateTrackEligibilityAndRatings(boolean worked, boolean interviewed,
                                                   NetworkReviewTrack track, NetworkReviewDtos.Draft draft) {
        if (track == NetworkReviewTrack.MISSION) {
            if (!worked) {
                throw new InvalidStateException("Only a company you won a mission with can be reviewed");
            }
            if (draft.paymentRating() == null) {
                throw new InvalidStateException("Payment rating is required for a mission review");
            }
        } else {
            if (!interviewed) {
                throw new InvalidStateException("Interview reviews require an interview, offer, or closed post-interview opportunity");
            }
            if (draft.communicationRating() == null || draft.technicalRelevanceRating() == null) {
                throw new InvalidStateException("Communication and technical relevance ratings are required for an interview review");
            }
        }
    }

    static ScreenedContent screenContent(ContactRepository contacts, NetworkReviewRepository reviews,
                                         Long userId, Long clientId, Long currentId, NetworkReviewDtos.Draft draft) {
        String text = draft.text().strip();
        String pros = cleanOptional(draft.pros());
        String cons = cleanOptional(draft.cons());
        String advice = cleanOptional(draft.advice());
        List<String> names = contacts.findByClientId(clientId).stream()
            .flatMap(contact -> NetworkReviewMapper.names(contact).stream()).toList();
        List<String> others = reviews.findByAuthorId(userId).stream()
            .filter(other -> !Objects.equals(other.getId(), currentId))
            .map(NetworkReview::getText).toList();
        Set<NetworkReviewFilter.Reason> reasons = new HashSet<>(NetworkReviewFilter.reasons(text, names, others));
        for (String extra : List.of(Objects.toString(pros, ""), Objects.toString(cons, ""), Objects.toString(advice, ""))) {
            if (!extra.isBlank()) {
                reasons.addAll(NetworkReviewFilter.reasons(extra, names, List.of()));
            }
        }
        return new ScreenedContent(text, pros, cons, advice, reasons);
    }

    static void populateReview(NetworkReview review, ReviewMetadata meta,
                               NetworkReviewDtos.Draft draft, ScreenedContent screened) {
        NetworkReviewTrack track = draft.resolvedTrack();
        review.setAuthorId(meta.userId());
        review.setCompanyKey(meta.companyKey());
        review.setCompanyName(meta.client().getCompanyName());
        review.setClientId(meta.client().getId());
        review.setKind(meta.kind());
        review.setTrack(track);
        review.setPaymentRating(track == NetworkReviewTrack.MISSION ? draft.paymentRating() : null);
        review.setProcessRating(draft.processRating());
        review.setRateRating(draft.rateRating());
        review.setWouldWorkAgain(track == NetworkReviewTrack.MISSION ? draft.wouldWorkAgain() : null);
        review.setEngineeringCultureRating(track == NetworkReviewTrack.MISSION ? draft.engineeringCultureRating() : null);
        review.setTechStackAutonomyRating(track == NetworkReviewTrack.MISSION ? draft.techStackAutonomyRating() : null);
        review.setRemoteRealityRating(track == NetworkReviewTrack.MISSION ? draft.remoteRealityRating() : null);
        review.setRenewalFriendlinessRating(track == NetworkReviewTrack.MISSION ? draft.renewalFriendlinessRating() : null);
        review.setMarginTransparencyRating(track == NetworkReviewTrack.MISSION ? draft.marginTransparencyRating() : null);
        review.setAdminSmoothnessRating(track == NetworkReviewTrack.MISSION ? draft.adminSmoothnessRating() : null);
        review.setAccountManagerRating(track == NetworkReviewTrack.MISSION ? draft.accountManagerRating() : null);
        review.setContractFairnessRating(track == NetworkReviewTrack.MISSION ? draft.contractFairnessRating() : null);
        review.setCommunicationRating(track == NetworkReviewTrack.INTERVIEW ? draft.communicationRating() : null);
        review.setTechnicalRelevanceRating(track == NetworkReviewTrack.INTERVIEW ? draft.technicalRelevanceRating() : null);
        review.setProcessTags(track == NetworkReviewTrack.INTERVIEW ? NetworkReviewMapper.serializeTags(draft.processTags()) : null);
        review.setText(screened.text());
        review.setPros(screened.pros());
        review.setCons(screened.cons());
        review.setAdvice(screened.advice());
        review.setMissionYear(draft.missionYear());
        review.setMissionQuarter(draft.missionQuarter());
        review.setPricingKind(draft.pricingKind());
        review.setWorkMode(draft.workMode());
        review.setTjmBracket(track == NetworkReviewTrack.MISSION ? NetworkReviewMapper.sanitizeBracket(draft.tjmBracket()) : null);
        review.setVerifiedBilling(meta.verifiedBilling());
        review.setVerifiedSiret(meta.verifiedSiret());
        review.setStatus(screened.reasons().isEmpty() ? NetworkReviewStatus.PUBLISHED : NetworkReviewStatus.HELD);
        review.setHeldReasons(screened.reasons().isEmpty() ? null :
            screened.reasons().stream().map(Enum::name).sorted().collect(Collectors.joining(",")));
    }

    private static String cleanOptional(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }
}
