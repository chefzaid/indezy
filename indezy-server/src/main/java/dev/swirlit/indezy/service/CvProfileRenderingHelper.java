package dev.swirlit.indezy.service;

import dev.swirlit.indezy.dto.CareerDtos;
import dev.swirlit.indezy.dto.CvProfileDtos;
import dev.swirlit.indezy.dto.DossierDto;
import dev.swirlit.indezy.model.CvProfile;
import dev.swirlit.indezy.model.enums.DocumentLanguage;
import dev.swirlit.indezy.model.enums.DossierFormat;
import dev.swirlit.indezy.model.enums.DossierLayout;
import dev.swirlit.indezy.pdf.DossierLook;
import dev.swirlit.indezy.pdf.PagePreview;

import java.util.Optional;

/**
 * Transaction-safe CV profile dossier rendering and page-preview helpers for {@link CvProfileService}, keeping
 * PDF/DOCX/image rendering outside database transactions.
 */
final class CvProfileRenderingHelper {

    private CvProfileRenderingHelper() {
    }

    /** What a dossier is drawn from: its facts as the profile shapes them, its language and its look. */
    private record Drawing(DossierDto dossier, DocumentLanguage language, DossierLook look) {
    }

    static ActivityReportService.PdfFile publicFile(CvProfileService service, Long userId, Long freelanceId, Long id,
                                                    DossierLayout layout, DocumentLanguage language, DossierFormat format) {
        Drawing drawing = service.transactions.read(() -> {
            CvProfile profile = service.inLanguage(freelanceId, service.owned(freelanceId, id), language);
            return new Drawing(service.shaped(userId, freelanceId, profile, layout),
                language == null ? profile.getLanguage() : language, service.look(profile, userId, layout));
        });
        return service.dossiers.render(drawing.dossier(), drawing.language(), format, drawing.look());
    }

    static ActivityReportService.PdfFile file(CvProfileService service, Long userId, Long freelanceId, Long id,
                                              DossierLayout layout, DocumentLanguage language, DossierFormat format) {
        Drawing drawing = service.transactions.write(() -> drawing(service, userId, freelanceId, id, layout, language));
        return service.dossiers.render(drawing.dossier(), drawing.language(), format, drawing.look());
    }

    static ActivityReportService.PdfFile fileWithin(CvProfileService service, Long userId, Long freelanceId, Long id,
                                                    DossierLayout layout, DocumentLanguage language, DossierFormat format) {
        Drawing drawing = service.transactions == null ? drawing(service, userId, freelanceId, id, layout, language) :
            service.transactions.write(() -> drawing(service, userId, freelanceId, id, layout, language));
        return service.dossiers.render(drawing.dossier(), drawing.language(), format, drawing.look());
    }

    static ActivityReportService.PdfFile defaultFile(CvProfileService service, Long userId, Long freelanceId,
                                                     DossierLayout layout, DocumentLanguage language, DossierFormat format) {
        Optional<Drawing> drawing = service.transactions.write(() -> service.profiles.findFirstByFreelanceIdAndDefaultProfileTrue(freelanceId)
            .filter(profile -> !profile.isArchived())
            .map(profile -> {
                CvProfile drawn = service.inLanguage(freelanceId, profile, language);
                service.exported(drawn);
                DocumentLanguage chosenLanguage = language == null ? drawn.getLanguage() : language;
                return new Drawing(service.shaped(userId, freelanceId, drawn, layout), chosenLanguage, service.look(drawn, userId, layout));
            }));
        return drawing.map(drawn -> service.dossiers.render(drawn.dossier(), drawn.language(), format, drawn.look()))
            .orElseGet(() -> service.dossiers.file(userId, freelanceId, layout, language, format));
    }

    static PagePreview preview(CvProfileService service, Long userId, Long freelanceId, CvProfileDtos.Details details,
                               DossierLayout layout, int page) {
        CvProfile draft = new CvProfile();
        CvProfileService.write(draft, details);
        Drawing drawing = service.transactions.read(() -> new Drawing(
            CvProfileService.shape(service.dossiers.dossier(userId, freelanceId, layout), service.dossiers.missionIds(freelanceId),
                service.career.experiences(freelanceId).stream().map(CareerDtos.Experience::id).toList(), CvProfileService.dto(draft)),
            draft.getLanguage(), service.look(draft, userId, layout)));
        return service.dossiers.preview(drawing.dossier(), drawing.language(), drawing.look(), page);
    }

    private static Drawing drawing(CvProfileService service, Long userId, Long freelanceId, Long id,
                                   DossierLayout layout, DocumentLanguage language) {
        CvProfile profile = service.inLanguage(freelanceId, service.owned(freelanceId, id), language);
        service.exported(profile);
        return new Drawing(service.shaped(userId, freelanceId, profile, layout), language == null ? profile.getLanguage() : language,
            service.look(profile, userId, layout));
    }
}
