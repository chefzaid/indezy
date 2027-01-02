package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.CvShareDtos;
import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.exception.InvalidStateException;
import dev.swirlit.indezy.exception.ResourceNotFoundException;
import dev.swirlit.indezy.model.CvShare;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.repository.CvShareRepository;
import dev.swirlit.indezy.repository.UserRepository;
import dev.swirlit.indezy.util.Tokens;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * CV profiles and CV versions shared through a link of their own (see docs/features.md#cv-profiles): the token is shown
 * once and only its SHA-256 is kept; the link opens the profile's or the version's dossier, named or anonymized as
 * chosen, until it expires (1 to 30 days) or is revoked, each opening and download counted. The dossier is drawn when it
 * is opened, from the profile as it is then.
 */
@Service
@RequiredArgsConstructor
public class CvShareService {

    static final int DEFAULT_DAYS = 7;
    static final int MAX_ACTIVE = 20;

    private final CvShareRepository shares;
    private final CvProfileService profiles;
    private final CvAuditService audits;
    private final CvVersionService versions;
    private final Clock clock;
    private final Transactions transactions;
    private UserRepository users;

    @Autowired(required = false)
    void setUsers(UserRepository userRepo) {
        this.users = userRepo;
    }

    /** The profiles' names, archived profile IDs, and the versions shared, to name each link by. */
    private record Names(Map<Long, String> profiles, Set<Long> archivedProfiles, Map<Long, CvVersionService.Named> versions) {
    }

    @Transactional(readOnly = true)
    public List<CvShareDtos.Share> list(Long freelanceId) {
        List<CvShare> links = shares.findByFreelanceIdOrderByCreatedAtDescIdDesc(freelanceId);
        List<CvProfileDtos.Profile> allProfiles = profiles.list(freelanceId);
        Map<Long, String> profileNames = allProfiles.stream()
            .collect(Collectors.toMap(CvProfileDtos.Profile::id, CvProfileDtos.Profile::name, (first, second) -> first));
        Set<Long> archivedProfiles = allProfiles.stream().filter(CvProfileDtos.Profile::archived)
            .map(CvProfileDtos.Profile::id).collect(Collectors.toSet());
        Map<Long, CvVersionService.Named> shared = links.stream().anyMatch(share -> share.getVersionId() != null) ?
            versions.named(freelanceId) : Map.of();
        Names names = new Names(profileNames, archivedProfiles, shared);
        return links.stream().map(share -> dto(share, names)).toList();
    }

    @Transactional
    public CvShareDtos.CreatedShare create(Long userId, Long freelanceId, CvShareDtos.ShareRequest request) {
        if ((request.profileId() == null) == (request.versionId() == null)) {
            throw new IllegalArgumentException("Share either a CV profile or a CV version");
        }
        CvProfileDtos.Profile profile = request.profileId() == null ? null : profiles.list(freelanceId).stream()
            .filter(candidate -> candidate.id().equals(request.profileId())).findFirst()
            .orElseThrow(() -> new ResourceNotFoundException("CV profile not found"));
        if (profile != null && profile.archived()) {
            throw new InvalidStateException("An archived CV profile cannot be shared");
        }
        CvVersionService.Version version = request.versionId() == null ? null : versions.find(freelanceId, request.versionId());
        if (list(freelanceId).stream().filter(CvShareDtos.Share::active).count() >= MAX_ACTIVE) {
            throw new InvalidStateException("Up to " + MAX_ACTIVE + " links can be open at once: revoke one first");
        }
        DossierLayout layout = request.layout() == null ? DossierLayout.NAMED : request.layout();
        if (layout == DossierLayout.ANONYMOUS) {
            List<String> leaks = profile != null ?
                audits.audit(userId, freelanceId, profile.id(), layout).findings().stream()
                    .filter(finding -> finding.check() == CvAuditService.Check.LEAK).map(CvAuditService.Finding::detail).toList() :
                audits.leaks(userId, freelanceId, versions.shapedDossier(userId, freelanceId, version.id(), layout));
            if (!leaks.isEmpty()) {
                throw new InvalidStateException("The anonymized CV still names " + String.join(", ", leaks) + ": change its wording before sharing it");
            }
        }
        String token = Tokens.random();
        CvShare share = new CvShare();
        share.setFreelanceId(freelanceId);
        share.setUserId(userId);
        share.setProfileId(profile == null ? null : profile.id());
        share.setVersionId(version == null ? null : version.id());
        share.setRecipient(request.recipient().strip());
        share.setLayout(layout);
        share.setTokenHash(Tokens.sha256Hex(token));
        share.setExpiresAt(clock.instant().plus(Duration.ofDays(request.days() == null ? DEFAULT_DAYS : request.days())));
        Names names = profile != null ? new Names(Map.of(profile.id(), profile.name()), Set.of(), Map.of()) :
            new Names(Map.of(), Set.of(), Map.of(version.id(), new CvVersionService.Named(version.label(), version.projectId())));
        return new CvShareDtos.CreatedShare(dto(shares.save(share), names), token);
    }

    /** Closes a link for good; a revoked link stays listed. */
    @Transactional
    public CvShareDtos.Share revoke(Long freelanceId, Long id) {
        return revoke(freelanceId, id, null);
    }

    /** Closes a CV share link for good with optional optimistic-lock version check. */
    @Transactional
    public CvShareDtos.Share revoke(Long freelanceId, Long id, Long version) {
        CvShare share = shares.findByIdAndFreelanceId(id, freelanceId).orElseThrow(() -> new ResourceNotFoundException("Link not found"));
        OptimisticLocks.check(CvShare.class, id, version, share.getVersion());
        if (share.getRevokedAt() == null) {
            share.setRevokedAt(clock.instant());
            shares.saveAndFlush(share);
        }
        return dto(share, namesFor(freelanceId, share));
    }

    /** Deletes a revoked, expired, or archived-profile link from the workspace history; active links must be revoked first. */
    @Transactional
    public void delete(Long freelanceId, Long id) {
        delete(freelanceId, id, null);
    }

    /** Deletes a revoked, expired, or archived-profile link with optional optimistic-lock version check. */
    @Transactional
    public void delete(Long freelanceId, Long id, Long version) {
        CvShare share = shares.findByIdAndFreelanceId(id, freelanceId).orElseThrow(() -> new ResourceNotFoundException("Link not found"));
        OptimisticLocks.check(share, version);
        boolean archivedProfile = share.getProfileId() != null && profiles.list(freelanceId).stream()
            .filter(candidate -> candidate.id().equals(share.getProfileId())).findFirst()
            .map(CvProfileDtos.Profile::archived).orElse(true);
        if (!archivedProfile && share.getRevokedAt() == null && share.getExpiresAt().isAfter(clock.instant())) {
            throw new InvalidStateException("Revoke an active share link before deleting it");
        }
        shares.delete(share);
    }

    private Names namesFor(Long freelanceId, CvShare share) {
        if (share.getVersionId() != null) {
            return new Names(Map.of(), Set.of(), versions.named(freelanceId));
        }
        List<CvProfileDtos.Profile> allProfiles = profiles.list(freelanceId);
        Map<Long, String> profileNames = allProfiles.stream()
            .collect(Collectors.toMap(CvProfileDtos.Profile::id, CvProfileDtos.Profile::name, (first, second) -> first));
        Set<Long> archivedProfiles = allProfiles.stream().filter(CvProfileDtos.Profile::archived)
            .map(CvProfileDtos.Profile::id).collect(Collectors.toSet());
        return new Names(profileNames, archivedProfiles, Map.of());
    }

    /** What the link shows, counted as an opening. */
    @Transactional
    public CvShareDtos.PublicShare open(String token) {
        CvShare share = valid(token);
        shares.opened(share.getId(), clock.instant());
        if (share.getVersionId() != null) {
            CvVersionService.Version version = version(share);
            DossierDto dossier = versions.shapedDossier(share.getUserId(), share.getFreelanceId(), version.id(), share.getLayout());
            return new CvShareDtos.PublicShare(dossier.name(), dossier.position(), version.language(), share.getLayout(), share.getExpiresAt());
        }
        CvProfileDtos.Profile profile = profile(share);
        DossierDto dossier = profiles.shapedDossier(share.getUserId(), share.getFreelanceId(), profile.id(), share.getLayout());
        return new CvShareDtos.PublicShare(dossier.name(), dossier.position(), profile.language(), share.getLayout(), share.getExpiresAt());
    }

    /**
     * The shared dossier, as a PDF or a Word document, counted as a download: counted in a short transaction, the dossier
     * then read and drawn as the profile's own download is, with no connection held while it is drawn.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile file(String token, DossierFormat format) {
        return file(token, format, false);
    }

    /**
     * The shared dossier as a PDF or Word document. When {@code preview} is true (inline browser preview), it neither
     * increments {@code downloadCount} nor records an {@code EXPORT} revision.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ActivityReportService.PdfFile file(String token, DossierFormat format, boolean preview) {
        record Shared(Long userId, Long freelanceId, Long profileId, Long versionId, DossierLayout layout) {
        }
        Shared shared = preview ?
            transactions.read(() -> {
                CvShare share = valid(token);
                return share.getVersionId() != null ?
                    new Shared(share.getUserId(), share.getFreelanceId(), null, version(share).id(), share.getLayout()) :
                    new Shared(share.getUserId(), share.getFreelanceId(), profile(share).id(), null, share.getLayout());
            }) :
            transactions.write(() -> {
                CvShare share = valid(token);
                shares.downloaded(share.getId());
                return share.getVersionId() != null ?
                    new Shared(share.getUserId(), share.getFreelanceId(), null, version(share).id(), share.getLayout()) :
                    new Shared(share.getUserId(), share.getFreelanceId(), profile(share).id(), null, share.getLayout());
            });
        if (shared.versionId() != null) {
            return versions.file(shared.userId(), shared.freelanceId(), shared.versionId(), shared.layout(), format);
        }
        return preview ?
            profiles.publicFile(shared.userId(), shared.freelanceId(), shared.profileId(), shared.layout(), null, format) :
            profiles.file(shared.userId(), shared.freelanceId(), shared.profileId(), shared.layout(), null, format);
    }

    private CvVersionService.Version version(CvShare share) {
        try {
            return versions.find(share.getFreelanceId(), share.getVersionId());
        } catch (ResourceNotFoundException gone) {
            throw new ResourceNotFoundException("Link invalid or expired");
        }
    }

    private CvProfileDtos.Profile profile(CvShare share) {
        return profiles.list(share.getFreelanceId()).stream()
            .filter(candidate -> candidate.id().equals(share.getProfileId()) && !candidate.archived())
            .findFirst()
            .orElseThrow(() -> new ResourceNotFoundException("Link invalid or expired"));
    }

    /** A link that still opens and whose owner is active; any other token reads as not found. */
    private CvShare valid(String token) {
        if (token == null || token.isBlank()) {
            throw new ResourceNotFoundException("Link invalid or expired");
        }
        return shares.findByTokenHash(Tokens.sha256Hex(token.strip()))
            .filter(share -> share.getRevokedAt() == null && share.getExpiresAt().isAfter(clock.instant()))
            .filter(share -> ownerActive(share.getUserId()))
            .orElseThrow(() -> new ResourceNotFoundException("Link invalid or expired"));
    }

    private boolean ownerActive(Long userId) {
        UserRepository userRepo = this.users;
        if (userRepo == null) {
            return true;
        }
        return userId != null && userRepo.findById(userId).map(User::isActive).orElse(false);
    }

    private CvShareDtos.Share dto(CvShare share, Names names) {
        boolean archivedProfile = share.getProfileId() != null && names.archivedProfiles().contains(share.getProfileId());
        boolean active = !archivedProfile && share.getRevokedAt() == null && share.getExpiresAt().isAfter(clock.instant());
        CvVersionService.Named version = share.getVersionId() == null ? null : names.versions().get(share.getVersionId());
        String name = share.getVersionId() == null ? names.profiles().get(share.getProfileId()) : version == null ? null : version.label();
        return new CvShareDtos.Share(share.getId(), share.getProfileId(), name, share.getRecipient(), share.getLayout(),
            share.getCreatedAt(), share.getExpiresAt(), share.getRevokedAt(), active, share.getOpenCount(), share.getDownloadCount(),
            share.getLastOpenedAt(), share.getVersionId(), version == null ? null : version.projectId(), share.getVersion());
    }
}
