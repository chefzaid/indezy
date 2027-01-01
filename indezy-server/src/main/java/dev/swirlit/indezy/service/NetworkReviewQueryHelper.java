package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.NetworkReviewDtos;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.NetworkReview;
import dev.swirlit.indezy.model.NetworkReviewVote;
import dev.swirlit.indezy.model.enums.NetworkReviewKind;
import dev.swirlit.indezy.model.enums.NetworkReviewStatus;
import dev.swirlit.indezy.model.enums.NetworkReviewTrack;
import dev.swirlit.indezy.repository.NetworkReviewRepository;
import dev.swirlit.indezy.repository.NetworkReviewVoteRepository;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Package-private query & DTO-assembly helpers extracted from {@link NetworkReviewService}. */
final class NetworkReviewQueryHelper {

    private NetworkReviewQueryHelper() {
    }

    record CompanyContext(Long userId, Client client, NetworkReviewKind kind, boolean worked, boolean interviewed,
                          NetworkReviewTrack trackFilter, boolean verifiedOnly, String sort,
                          LocalDateTime trendCutoff, int tjmKAnonymity) {
    }

    static NetworkReviewDtos.Company assembleCompany(CompanyContext ctx, List<String> keys,
                                                     NetworkReviewRepository reviews,
                                                     NetworkReviewVoteRepository reviewVotes) {
        List<NetworkReview> rawShown = keys.size() == 1 ?
            reviews.findByCompanyKeyAndStatusOrderByUpdatedAtDescIdDesc(keys.getFirst(), NetworkReviewStatus.PUBLISHED) :
            reviews.findByCompanyKeyInAndStatusOrderByUpdatedAtDescIdDesc(keys, NetworkReviewStatus.PUBLISHED);
        List<NetworkReview> allUnique = NetworkReviewMapper.deduplicateByAuthorAndTrack(rawShown);

        List<NetworkReview> missionReviews = allUnique.stream()
            .filter(r -> NetworkReviewStats.safeTrack(r) == NetworkReviewTrack.MISSION).toList();
        List<NetworkReview> interviewReviews = allUnique.stream()
            .filter(r -> NetworkReviewStats.safeTrack(r) == NetworkReviewTrack.INTERVIEW).toList();

        NetworkReviewMapper.VoteIndex votes = loadVotes(allUnique, ctx.userId(), reviewVotes);
        List<NetworkReview> visible = allUnique.stream()
            .filter(r -> ctx.trackFilter() == null || NetworkReviewStats.safeTrack(r) == ctx.trackFilter())
            .filter(r -> !ctx.verifiedOnly() || r.isVerifiedBilling())
            .sorted(NetworkReviewMapper.comparator(ctx.sort(), votes.counts()))
            .toList();

        Optional<NetworkReview> mineMission = findMine(ctx.userId(), keys, NetworkReviewTrack.MISSION, reviews);
        Optional<NetworkReview> mineInterview = findMine(ctx.userId(), keys, NetworkReviewTrack.INTERVIEW, reviews);

        NetworkReviewDtos.MissionAverages missionAvg = NetworkReviewStats.missionAverages(missionReviews);
        NetworkReviewDtos.InterviewAverages interviewAvg = NetworkReviewStats.interviewAverages(interviewReviews);
        NetworkReviewDtos.TrendSummary trend = NetworkReviewStats.trend(missionReviews, ctx.trendCutoff());
        List<NetworkReviewDtos.BracketCount> brackets = NetworkReviewStats.tjmBrackets(missionReviews, ctx.tjmKAnonymity());
        int verifiedCount = (int) allUnique.stream().filter(NetworkReview::isVerifiedBilling).count();

        return new NetworkReviewDtos.Company(
            ctx.client().getCompanyName(),
            ctx.kind(),
            allUnique.size(),
            missionAvg.payment(),
            missionAvg.process(),
            missionAvg.rate(),
            visible.stream().map(r -> NetworkReviewMapper.toDto(r, ctx.userId(), votes)).toList(),
            mineMission.map(NetworkReviewMapper::mine).orElse(null),
            ctx.worked(),
            ctx.interviewed(),
            mineInterview.map(NetworkReviewMapper::mine).orElse(null),
            missionReviews.size(),
            interviewReviews.size(),
            verifiedCount,
            missionAvg,
            interviewAvg,
            trend,
            brackets);
    }

    static Optional<NetworkReview> findMine(Long userId, List<String> keys, NetworkReviewTrack track,
                                            NetworkReviewRepository reviews) {
        Optional<NetworkReview> found = keys.size() == 1 ?
            reviews.findByAuthorIdAndCompanyKeyAndTrack(userId, keys.getFirst(), track) :
            reviews.findFirstByAuthorIdAndCompanyKeyInAndTrack(userId, keys, track);
        if (found.isPresent() || track != NetworkReviewTrack.MISSION) {
            return found;
        }
        return keys.size() == 1 ?
            reviews.findByAuthorIdAndCompanyKey(userId, keys.getFirst())
                .filter(r -> NetworkReviewStats.safeTrack(r) == NetworkReviewTrack.MISSION) :
            reviews.findFirstByAuthorIdAndCompanyKeyIn(userId, keys)
                .filter(r -> NetworkReviewStats.safeTrack(r) == NetworkReviewTrack.MISSION);
    }

    static NetworkReviewMapper.VoteIndex loadVotes(List<NetworkReview> shown, Long userId,
                                                   NetworkReviewVoteRepository reviewVotes) {
        if (reviewVotes == null || shown.isEmpty()) {
            return new NetworkReviewMapper.VoteIndex(Map.of(), Set.of());
        }
        List<Long> ids = shown.stream().map(NetworkReview::getId).filter(Objects::nonNull).toList();
        if (ids.isEmpty()) {
            return new NetworkReviewMapper.VoteIndex(Map.of(), Set.of());
        }
        Map<Long, Long> counts = new HashMap<>();
        Set<Long> mine = new HashSet<>();
        for (NetworkReviewVote vote : reviewVotes.findByReviewIdIn(ids)) {
            counts.merge(vote.getReviewId(), 1L, Long::sum);
            if (userId.equals(vote.getUserId())) {
                mine.add(vote.getReviewId());
            }
        }
        return new NetworkReviewMapper.VoteIndex(counts, mine);
    }
}
