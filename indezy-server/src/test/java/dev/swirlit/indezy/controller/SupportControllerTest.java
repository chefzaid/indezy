package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.SupportDtos;
import dev.swirlit.indezy.model.SupportAttachment;
import dev.swirlit.indezy.model.SupportRequest;
import dev.swirlit.indezy.service.SupportService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SupportControllerTest {

    @Mock
    private SupportService support;

    private SupportController controller;

    @BeforeEach
    void setUp() {
        controller = new SupportController(support);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(7L, null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void coversCreateContactAttachFileMineReplyResolveAdminReceivedAndLifecycleEndpoints() throws IOException {
        SupportDtos.NewRequest newReq = new SupportDtos.NewRequest(SupportRequest.Kind.PROBLEM, "Subj", "Desc", null);
        SupportDtos.Request dto = new SupportDtos.Request(1L, SupportRequest.Kind.PROBLEM, "Subj", "Desc", null,
            SupportRequest.Status.OPEN, null, null, null, List.of(), List.of(), 0L);
        when(support.create(7L, newReq)).thenReturn(dto);
        assertThat(controller.create(newReq)).isSameAs(dto);

        SupportDtos.VisitorRequest visitor = new SupportDtos.VisitorRequest(
            "ada@example.com", SupportRequest.Kind.QUESTION, "Hi", "Help", null, null);
        controller.contact(visitor, new MockHttpServletRequest());
        verify(support).contact(any(), eq(visitor));

        // Oversized attachment rejected; valid attachment forwarded
        MockMultipartFile tooBig = new MockMultipartFile("file", "big.png", "image/png", new byte[SupportAttachment.MAX_BYTES + 1]);
        assertThatThrownBy(() -> controller.attach(1L, tooBig)).isInstanceOf(IllegalArgumentException.class);
        MockMultipartFile okFile = new MockMultipartFile("file", "cap.png", "image/png", new byte[] {1, 2});
        SupportDtos.Attachment attDto = new SupportDtos.Attachment(5L, 1L, "cap.png", "image/png", 2L);
        when(support.attach(7L, 1L, "cap.png", new byte[] {1, 2})).thenReturn(attDto);
        assertThat(controller.attach(1L, okFile)).isSameAs(attDto);

        // File download: image inline vs pdf attachment
        SupportAttachment img = new SupportAttachment();
        img.setFileName("cap.png");
        img.setContentType("image/png");
        img.setContent(new byte[] {1});
        when(support.file(7L, 1L, 5L)).thenReturn(img);
        assertThat(controller.file(1L, 5L).getStatusCode()).isEqualTo(HttpStatus.OK);

        SupportAttachment pdf = new SupportAttachment();
        pdf.setFileName("trace.pdf");
        pdf.setContentType("application/pdf");
        pdf.setContent(new byte[] {2});
        when(support.file(7L, 1L, 6L)).thenReturn(pdf);
        assertThat(controller.file(1L, 6L).getStatusCode()).isEqualTo(HttpStatus.OK);

        when(support.mine(7L)).thenReturn(List.of(dto));
        assertThat(controller.mine()).containsExactly(dto);

        SupportDtos.Reply reply = new SupportDtos.Reply("Still happening");
        when(support.reply(7L, 1L, reply)).thenReturn(dto);
        assertThat(controller.reply(1L, reply)).isSameAs(dto);

        when(support.resolve(7L, 1L, null)).thenReturn(dto);
        assertThat(controller.resolve(1L, null)).isSameAs(dto);

        // Admin received: paged without filters, paged with blank q, paged with kind, paged with non-blank q, unpaged
        when(support.received(eq(7L), any(PageRequest.class))).thenReturn(new PageImpl<>(List.of()));
        assertThat(controller.received(0, 10, null, null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(controller.received(0, 10, null, "   ").getStatusCode()).isEqualTo(HttpStatus.OK);

        when(support.received(7L, SupportRequest.Kind.PROBLEM, null)).thenReturn(List.of());
        assertThat(controller.received(0, 10, SupportRequest.Kind.PROBLEM, null).getStatusCode()).isEqualTo(HttpStatus.OK);

        when(support.received(7L, null, "pdf")).thenReturn(List.of());
        assertThat(controller.received(0, 10, null, "pdf").getStatusCode()).isEqualTo(HttpStatus.OK);

        when(support.received(7L, null, null)).thenReturn(List.of());
        ResponseEntity<List<SupportDtos.Received>> unpaged = controller.received(null, null, null, null);
        assertThat(unpaged.getStatusCode()).isEqualTo(HttpStatus.OK);

        SupportDtos.Answer answer = new SupportDtos.Answer("Fixed", true);
        when(support.answer(7L, 1L, answer)).thenReturn(dto);
        assertThat(controller.answer(1L, answer)).isSameAs(dto);
        when(support.close(7L, 1L, null)).thenReturn(dto);
        assertThat(controller.close(1L, null)).isSameAs(dto);
        when(support.reopen(7L, 1L, null)).thenReturn(dto);
        assertThat(controller.reopen(1L, null)).isSameAs(dto);
    }
}
