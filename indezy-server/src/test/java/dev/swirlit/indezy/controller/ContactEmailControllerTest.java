package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.ContactInteractionDto;
import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.service.AccessGuard;
import dev.swirlit.indezy.service.ContactEmailScheduleService;
import dev.swirlit.indezy.service.ContactEmailService;
import dev.swirlit.indezy.service.InboundEmailService;
import dev.swirlit.indezy.service.ProspectionCampaignService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ContactEmailControllerTest {

    private static final String VALID_TOKEN = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdef0123456789_";

    @Mock
    private ContactEmailService emails;
    @Mock
    private ContactEmailScheduleService schedule;
    @Mock
    private ProspectionCampaignService campaigns;
    @Mock
    private AccessGuard accessGuard;
    @Mock
    private InboundEmailService inbound;

    private ContactEmailController controller;

    @BeforeEach
    void setUp() {
        controller = new ContactEmailController(emails, schedule, campaigns, accessGuard, inbound);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(1L, null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void coversRecordRedactionsNullListGuardsCampaignScheduleRemindCancelAndRetryEndpoints() {
        ContactEmailController.SendRequest sendReq = new ContactEmailController.SendRequest(
            10L, "Secret subject", "Secret body", true, false, DocumentLanguage.FR, true, 5L, null, null, null, null, false);
        assertThat(sendReq.toString()).isEqualTo("SendRequest[projectId=10, track=true]");

        ContactEmailController.ScheduledDraft draft = new ContactEmailController.ScheduledDraft(2L, "Subj", "Body", null);
        assertThat(draft.toString()).isEqualTo("ScheduledDraft[contactId=2]");
        assertThat(new ContactEmailController.ScheduleRequest(null, false, DocumentLanguage.FR, 2, 5, null, null).emails()).isNull();
        assertThat(new ContactEmailController.ReminderRequest(5L, null, null).emails()).isNull();

        when(accessGuard.requireWorkspace(null)).thenReturn(1L);
        when(campaigns.require(1L, 5L)).thenReturn(5L);
        ContactInteractionDto sent = new ContactInteractionDto(1L, 2L, "Bob", null, null, null, null, null, null, null, null, null, null, null);
        when(emails.send(any(), eq(1L), eq(2L), any())).thenReturn(sent);
        assertThat(controller.send(2L, sendReq)).isSameAs(sent);

        ContactEmailController.SendRequest noCampaign = new ContactEmailController.SendRequest(
            null, "Subj", "Body", null, null, null, null, null, null, null, null, null, null);
        assertThat(controller.send(2L, noCampaign)).isSameAs(sent);

        CvProfileDtos.Profile profile = new CvProfileDtos.Profile(
            7L, "Java", false, DocumentLanguage.FR, null, null, null, null, null, null, null, false, null, null, false,
            null, null, null, null, null, null, null, null, null);
        when(emails.cvProfileFor(any(), eq(1L), eq(2L), eq(10L))).thenReturn(Optional.of(profile));
        assertThat(controller.cvProfile(2L, 10L).getStatusCode()).isEqualTo(HttpStatus.OK);
        when(emails.cvProfileFor(any(), eq(1L), eq(2L), eq(null))).thenReturn(Optional.empty());
        assertThat(controller.cvProfile(2L, null).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        when(emails.cvProfilesFor(any(), eq(1L), eq(List.of(2L)))).thenReturn(Map.of(2L, profile));
        assertThat(controller.cvProfiles(List.of(2L))).hasSize(1);

        when(schedule.schedule(any(), eq(1L), any())).thenReturn(List.of());
        assertThat(controller.schedule(new ContactEmailController.ScheduleRequest(List.of(draft), true, DocumentLanguage.EN, 3, 10, 5L, null)))
            .isEmpty();
        assertThat(controller.schedule(new ContactEmailController.ScheduleRequest(List.of(draft), null, null, 1, 5, null, null)))
            .isEmpty();

        when(schedule.remind(any(), eq(1L), eq(5L), any(), eq(DocumentLanguage.FR))).thenReturn(List.of());
        assertThat(controller.remind(new ContactEmailController.ReminderRequest(5L, List.of(draft), null))).isEmpty();
        when(schedule.remind(any(), eq(1L), eq(5L), any(), eq(DocumentLanguage.EN))).thenReturn(List.of());
        assertThat(controller.remind(new ContactEmailController.ReminderRequest(5L, List.of(draft), DocumentLanguage.EN))).isEmpty();

        controller.cancel(9L);
        verify(schedule).cancel(1L, 9L);
        when(schedule.cancelBulk(1L, List.of(1L, 2L))).thenReturn(2);
        assertThat(controller.cancelBulk(List.of(1L, 2L))).containsEntry("cancelled", 2);
        when(schedule.cancelCampaign(1L, 5L)).thenReturn(3);
        assertThat(controller.cancelCampaign(5L)).containsEntry("cancelled", 3);
        controller.retryScheduled(9L, null);
        verify(schedule).retryFailed(1L, 9L);
    }

    @Test
    void coversInboundWebhookSizeAndRefusalObjectionAndTrackingPixelTokenValidation() throws InterruptedException {
        // Inbound: oversized payload -> 413, null body & accepted -> 204, refused -> 401
        String huge = "x".repeat(ContactEmailController.MAX_INBOUND_WEBHOOK_BYTES + 1);
        assertThat(controller.inbound("id", "ts", "sig", huge).getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);

        when(inbound.receive(any())).thenReturn(InboundEmailService.Outcome.RECORDED);
        assertThat(controller.inbound("id", "ts", "sig", null).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(controller.inbound("id", "ts", "sig", "{}").getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        when(inbound.receive(any())).thenReturn(InboundEmailService.Outcome.REFUSED);
        assertThat(controller.inbound("id", "ts", "sig", "{}").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Objection GET & POST: invalid length, invalid chars, valid unknown, valid known
        assertThat(controller.objectionPage("short").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(controller.objectionPage("!".repeat(43)).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        when(emails.objection(VALID_TOKEN)).thenReturn(Optional.empty());
        assertThat(controller.objectionPage(VALID_TOKEN).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        when(emails.objection(VALID_TOKEN)).thenReturn(Optional.of(new ContactEmailService.Objection("Bob", "Ada <Lovelace>")));
        ResponseEntity<String> okPage = controller.objectionPage(VALID_TOKEN);
        assertThat(okPage.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(okPage.getBody()).contains("Ada &lt;Lovelace&gt;");

        assertThat(controller.object("short").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        when(emails.object(VALID_TOKEN)).thenReturn(false);
        assertThat(controller.object(VALID_TOKEN).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        when(emails.object(VALID_TOKEN)).thenReturn(true);
        assertThat(controller.object(VALID_TOKEN).getStatusCode()).isEqualTo(HttpStatus.OK);

        // Tracking pixel: invalid tokens do not record opens, valid token does
        assertThat(controller.pixel("short").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(controller.pixel("!".repeat(43)).getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(emails, never()).opened(any());
        assertThat(controller.pixel(VALID_TOKEN).getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(emails).opened(VALID_TOKEN);
    }
}
