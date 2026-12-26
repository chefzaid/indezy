package dev.swirlit.indezy.controller;

import dev.swirlit.indezy.dto.PublicProfileDto;
import dev.swirlit.indezy.exception.TooManyRequestsException;
import dev.swirlit.indezy.service.PublicProfileService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PublicProfileControllerTest {

    @Test
    void coversViewPublicCvContentTypeFallbackAndRateLimit() {
        PublicProfileService profiles = mock(PublicProfileService.class);
        PublicProfileController controller = new PublicProfileController(profiles);

        PublicProfileDto dto = mock(PublicProfileDto.class);
        when(profiles.view("zaid")).thenReturn(dto);
        assertThat(controller.view("zaid")).isSameAs(dto);

        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("198.51.100.10");

        when(profiles.publicCvFile("zaid"))
            .thenReturn(new PublicProfileService.PublicCvDownload("cv.pdf", null, new byte[] {1, 2}))
            .thenReturn(new PublicProfileService.PublicCvDownload("cv.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", new byte[] {3, 4}));

        ResponseEntity<byte[]> first = controller.publicCv("zaid", req);
        assertThat(first.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
        assertThat(first.getBody()).containsExactly(1, 2);

        ResponseEntity<byte[]> second = controller.publicCv("zaid", req);
        assertThat(second.getHeaders().getContentType().toString()).contains("wordprocessingml");
        assertThat(second.getBody()).containsExactly(3, 4);

        // Exhaust the 20/min limiter (2 already used)
        for (int i = 0; i < 18; i++) {
            controller.publicCv("zaid", req);
        }
        assertThatThrownBy(() -> controller.publicCv("zaid", req))
            .isInstanceOf(TooManyRequestsException.class);
    }
}
