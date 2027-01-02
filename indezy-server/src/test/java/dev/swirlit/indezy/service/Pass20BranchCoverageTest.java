package dev.swirlit.indezy.service;

import dev.swirlit.indezy.ai.AiController;
import dev.swirlit.indezy.ai.ProfileImportAiService;
import dev.swirlit.indezy.controller.UserController;
import dev.swirlit.indezy.dto.ContactPersonalDataDto;
import dev.swirlit.indezy.media.ImageDimensions;
import dev.swirlit.indezy.media.MalwareScanner;
import dev.swirlit.indezy.model.Client;
import dev.swirlit.indezy.model.Contact;
import dev.swirlit.indezy.model.Freelance;
import dev.swirlit.indezy.model.Project;
import dev.swirlit.indezy.model.User;
import dev.swirlit.indezy.repository.ContactInteractionRepository;
import dev.swirlit.indezy.repository.ContactRelationRepository;
import dev.swirlit.indezy.repository.ContactRepository;
import dev.swirlit.indezy.repository.ProjectRepository;
import dev.swirlit.indezy.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Pass 20 targeted unit tests covering ClamAV malware scanning on {@link AiController}, {@link UserService},
 * and {@link UserController}, {@link ImageDimensions} WebP/header branches, and {@link ContactPrivacyService}
 * CRA validator assignments.
 */
class Pass20BranchCoverageTest {

    @Test
    void clamAvScannerRejectsInfectedUploadsAcrossAiUserAvatarAndWorkspaceImport() {
        MalwareScanner scanner = mock(MalwareScanner.class);
        when(scanner.scan(any())).thenReturn(Optional.of("Eicar-Test-Signature"));

        AccessGuard accessGuard = mock(AccessGuard.class);
        when(accessGuard.requireWorkspace(null)).thenReturn(10L);
        AiController aiController = new AiController(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, accessGuard);
        ReflectionTestUtils.invokeMethod(aiController, "setMalwareScanner", scanner);

        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(7L, null, List.of()));
        try {
            MockMultipartFile pdf = new MockMultipartFile("file", "cv.pdf", "application/pdf", "%PDF-1.4 bad".getBytes(StandardCharsets.UTF_8));
            assertThatThrownBy(() -> aiController.profileImport(pdf))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Eicar-Test-Signature");
            assertThatThrownBy(() -> aiController.postingPdf(pdf))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Eicar-Test-Signature");

            UserRepository userRepo = mock(UserRepository.class);
            User u = new User();
            u.setId(7L);
            when(userRepo.findById(7L)).thenReturn(Optional.of(u));
            UserService userService = new UserService(userRepo, mock(dev.swirlit.indezy.mapper.UserMapper.class),
                mock(PasswordEncoder.class), mock(TotpService.class),
                mock(dev.swirlit.indezy.repository.FreelanceRepository.class),
                mock(dev.swirlit.indezy.mail.ResendMailer.class), Transactions.inline());
            ReflectionTestUtils.invokeMethod(userService, "setMalwareScanner", scanner);
            byte[] png = new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};
            MockMultipartFile avatar = new MockMultipartFile("file", "avatar.png", "image/png", png);
            assertThatThrownBy(() -> userService.uploadAvatar(7L, avatar))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Eicar-Test-Signature");

            UserController userController = new UserController(userService, null, null, null, null, null, null, null, accessGuard);
            ReflectionTestUtils.invokeMethod(userController, "setMalwareScanner", scanner);
            MockMultipartFile exportJson = new MockMultipartFile("file", "export.json", "application/json",
                "{}".getBytes(StandardCharsets.UTF_8));
            assertThatThrownBy(() -> userController.previewImport(exportJson))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Eicar-Test-Signature");
            assertThatThrownBy(() -> userController.importData(exportJson))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Eicar-Test-Signature");
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertThat(ProfileImportAiService.FILE_MAX_BYTES).isPositive();
    }

    @Test
    void imageDimensionsCoversWebpVp8xVp8lVp8AndCorruptHeaderBranches() {
        assertThatCode(() -> ImageDimensions.checkMaxPixels(null, 100)).doesNotThrowAnyException();
        assertThatCode(() -> ImageDimensions.checkMaxPixels(new byte[0], 100)).doesNotThrowAnyException();
        assertThatCode(() -> ImageDimensions.checkMaxPixels("short".getBytes(StandardCharsets.US_ASCII), 100))
            .doesNotThrowAnyException();

        // VP8X: 10x10 allowed, 1000x1000 rejected
        byte[] vp8x = new byte[30];
        System.arraycopy("RIFFxxxxWEBPVP8X".getBytes(StandardCharsets.US_ASCII), 0, vp8x, 0, 16);
        vp8x[24] = 9;
        vp8x[27] = 9;
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8x, 100)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8x, 50)).isInstanceOf(IllegalArgumentException.class);

        // VP8L: signature 0x2F, 14-bit width-1 = 4 (5px), height-1 = 3 (4px) => 20px
        byte[] vp8l = new byte[25];
        System.arraycopy("RIFFxxxxWEBPVP8L".getBytes(StandardCharsets.US_ASCII), 0, vp8l, 0, 16);
        vp8l[20] = 0x2F;
        int packed = (4) | (3 << 14);
        vp8l[21] = (byte) (packed & 0xFF);
        vp8l[22] = (byte) ((packed >>> 8) & 0xFF);
        vp8l[23] = (byte) ((packed >>> 16) & 0xFF);
        vp8l[24] = (byte) ((packed >>> 24) & 0xFF);
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8l, 20)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8l, 10)).isInstanceOf(IllegalArgumentException.class);

        // VP8 lossy: 0x9D 0x01 0x2A, width = 8, height = 6 => 48px
        byte[] vp8 = new byte[30];
        System.arraycopy("RIFFxxxxWEBPVP8 ".getBytes(StandardCharsets.US_ASCII), 0, vp8, 0, 16);
        vp8[23] = (byte) 0x9D;
        vp8[24] = 0x01;
        vp8[25] = 0x2A;
        vp8[26] = 8;
        vp8[28] = 6;
        assertThatCode(() -> ImageDimensions.checkMaxPixels(vp8, 50)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ImageDimensions.checkMaxPixels(vp8, 20)).isInstanceOf(IllegalArgumentException.class);

        // Unknown RIFF WebP subchunk falls through without throwing
        byte[] unknownWebp = new byte[30];
        System.arraycopy("RIFFxxxxWEBPVVVV".getBytes(StandardCharsets.US_ASCII), 0, unknownWebp, 0, 16);
        assertThatCode(() -> ImageDimensions.checkMaxPixels(unknownWebp, 10)).doesNotThrowAnyException();
    }

    @Test
    void contactPrivacyServiceExportsPrimaryAndSecondaryValidatorAssignments() {
        ContactRepository contacts = mock(ContactRepository.class);
        ContactInteractionRepository interactions = mock(ContactInteractionRepository.class);
        ContactRelationRepository relations = mock(ContactRelationRepository.class);
        AccountEventService events = mock(AccountEventService.class);
        ProjectRepository projects = mock(ProjectRepository.class);

        ContactPrivacyService service = new ContactPrivacyService(contacts, interactions, relations,
            mock(ContactService.class), events, java.time.Clock.systemUTC());
        service.setProjectRepository(projects);

        Freelance fl = new Freelance();
        fl.setId(5L);
        Client cl = new Client();
        cl.setCompanyName("Acme");
        Contact contact = new Contact();
        contact.setId(40L);
        contact.setFreelance(fl);
        contact.setClient(cl);
        contact.setFirstName("Nadia");
        contact.setLastName("Ben");

        Project primaryProj = new Project();
        primaryProj.setId(101L);
        primaryProj.setRole("Lead Backend");
        primaryProj.setActivityValidator(contact);

        Project secondaryProj = new Project();
        secondaryProj.setId(102L);
        secondaryProj.setRole("Platform Architect");
        secondaryProj.setSecondaryActivityValidator(contact);

        when(contacts.findById(40L)).thenReturn(Optional.of(contact));
        when(interactions.findByContactIdOrderByOccurredOnDescIdDesc(40L)).thenReturn(List.of());
        when(relations.findInvolving(List.of(40L))).thenReturn(List.of());
        when(projects.findByActivityValidatorIdOrSecondaryActivityValidatorId(40L, 40L))
            .thenReturn(List.of(primaryProj, secondaryProj));

        ContactPersonalDataDto dto = service.personalData(40L, 7L);
        assertThat(dto.validatorAssignments()).hasSize(2);
        assertThat(dto.validatorAssignments().get(0).role()).isEqualTo("Lead Backend");
        assertThat(dto.validatorAssignments().get(0).secondary()).isFalse();
        assertThat(dto.validatorAssignments().get(1).role()).isEqualTo("Platform Architect");
        assertThat(dto.validatorAssignments().get(1).secondary()).isTrue();
    }
}
