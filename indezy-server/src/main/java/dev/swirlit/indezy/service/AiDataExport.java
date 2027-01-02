package dev.swirlit.indezy.service;

import dev.swirlit.indezy.model.enums.InboxEmailAction;
import dev.swirlit.indezy.model.enums.InboxEmailKind;
import dev.swirlit.indezy.repository.AutopilotDraftRepository;
import dev.swirlit.indezy.repository.AutopilotPackRepository;
import dev.swirlit.indezy.repository.InboxEmailRepository;
import dev.swirlit.indezy.repository.OfferVerdictRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * What the AI wrote and read for the workspace, for its data export (see docs/features.md#authentication-and-account-access): the offers it
 * triaged and what it said of them, the autopilot's drafts and application packs, and the emails forwarded to the inbox
 * address, as recorded (who sent them, their subject, what was done).
 */
@Service
@RequiredArgsConstructor
public class AiDataExport {

    /** Before any record: every one is exported. */
    private static final LocalDateTime EVER = LocalDateTime.of(2000, 1, 1, 0, 0);

    private final OfferVerdictRepository verdicts;
    private final AutopilotDraftRepository drafts;
    private final AutopilotPackRepository packs;
    private final InboxEmailRepository inbox;

    public record Verdict(Long offerId, boolean goodFit, String verdict, String dealBreakers, String likelyClient, LocalDateTime createdAt) {
    }

    public record Draft(Long contactId, Long projectId, String subject, String body, LocalDateTime createdAt) {
    }

    public record Pack(Long offerId, String subject, String message, String screening, Integer rate, LocalDateTime createdAt) {
    }

    public record InboxEmail(String sender, String subject, InboxEmailKind kind, InboxEmailAction action, Long contactId, Long projectId,
                             LocalDateTime receivedAt) {

        @Override
        public String toString() {
            return "InboxEmail[kind=" + kind + ", action=" + action + ", contactId=" + contactId + "]";
        }
    }

    public record Export(List<Verdict> offerVerdicts, List<Draft> autopilotDrafts, List<Pack> autopilotPacks, List<InboxEmail> inboxEmails) {

        public Export {
            offerVerdicts = List.copyOf(offerVerdicts);
            autopilotDrafts = List.copyOf(autopilotDrafts);
            autopilotPacks = List.copyOf(autopilotPacks);
            inboxEmails = List.copyOf(inboxEmails);
        }

        @Override
        public String toString() {
            return "Export[verdicts=" + offerVerdicts.size() + ", drafts=" + autopilotDrafts.size() +
                ", packs=" + autopilotPacks.size() + ", inbox=" + inboxEmails.size() + "]";
        }
    }

    @Transactional(readOnly = true)
    public Export export(Long freelanceId) {
        return new Export(
            verdicts.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(freelanceId, EVER).stream().map(verdict -> new Verdict(verdict.getOfferId(),
                verdict.isGoodFit(), verdict.getVerdict(), verdict.getDealBreakers(), verdict.getLikelyClient(), verdict.getCreatedAt())).toList(),
            drafts.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(freelanceId, EVER).stream().map(draft -> new Draft(draft.getContactId(),
                draft.getProjectId(), draft.getSubject(), draft.getBody(), draft.getCreatedAt())).toList(),
            packs.findByFreelanceIdAndCreatedAtAfterOrderByCreatedAtDesc(freelanceId, EVER).stream().map(pack -> new Pack(pack.getOfferId(),
                pack.getSubject(), pack.getMessage(), pack.getScreening(), pack.getRate(), pack.getCreatedAt())).toList(),
            inbox.findByFreelanceIdOrderByCreatedAtAsc(freelanceId).stream().map(email -> new InboxEmail(email.getSender(), email.getSubject(),
                email.getKind(), email.getAction(), email.getContactId(), email.getProjectId(), email.getCreatedAt())).toList());
    }
}
