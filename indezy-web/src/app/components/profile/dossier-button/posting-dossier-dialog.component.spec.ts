import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { AiCvRewrite } from '../../../models';
import { of, throwError } from 'rxjs';
import { AiService } from '../../../services/ai/ai.service';
import { ProfileCvService } from '../../../services/profile-cv/profile-cv.service';
import { PostingDossierDialogComponent } from './posting-dossier-dialog.component';

describe('PostingDossierDialogComponent', () => {
  let ai: jasmine.SpyObj<AiService>;
  let dialogRef: jasmine.SpyObj<MatDialogRef<PostingDossierDialogComponent>>;

  function create(keptFile = 'cv.pdf'): PostingDossierDialogComponent {
    ai = jasmine.createSpyObj('AiService', ['reviewPostingDossier', 'postingPdfText', 'reviewKeptCv']);
    dialogRef = jasmine.createSpyObj('MatDialogRef', ['close']);
    TestBed.configureTestingModule({
      imports: [PostingDossierDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: AiService, useValue: ai }, { provide: MatDialogRef, useValue: dialogRef },
        { provide: ProfileCvService, useValue: { info: () => of({ fileName: keptFile }) } }]
    });
    const fixture = TestBed.createComponent(PostingDossierDialogComponent);
    fixture.detectChanges();
    return fixture.componentInstance;
  }

  function pdfEvent(file: File): Event {
    const input = document.createElement('input');
    Object.defineProperty(input, 'files', { value: [file] });
    return { target: input } as unknown as Event;
  }

  it('has the AI tailor the dossier to the posting pasted, in the language chosen, then gives it back to review', () => {
    const component = create();
    const rewrite = { skills: [] } as unknown as AiCvRewrite;
    ai.reviewPostingDossier.and.returnValue(of(rewrite));

    component.make();
    expect(ai.reviewPostingDossier).not.toHaveBeenCalled();
    component.text.setValue('  Mission Kafka, 12 mois. ');
    component.language = 'EN';
    component.make();
    expect(ai.reviewPostingDossier).toHaveBeenCalledWith('Mission Kafka, 12 mois.', 'EN', false);
    // The dialog closes with it; asked again here, with the kept CV file.
    component.making = false;
    component.fromFile = true;
    component.make();
    expect(ai.reviewPostingDossier).toHaveBeenCalledWith('Mission Kafka, 12 mois.', 'EN', true);
    expect(dialogRef.close).toHaveBeenCalledWith({ rewrite, language: 'EN' });
  });

  it('reads the posting from its PDF, and says why one cannot be read', () => {
    const component = create();
    ai.postingPdfText.and.returnValue(of({ text: 'Mission Kafka', cut: true }));
    component.fromPdf(pdfEvent(new File(['%PDF'], 'posting.pdf')));
    expect(component.text.value).toBe('Mission Kafka');
    expect(component.pdfCut).toBeTrue();

    ai.postingPdfText.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400, error: { message: 'The PDF is protected' } })));
    component.fromPdf(pdfEvent(new File(['%PDF'], 'posting.pdf')));
    expect(component.errorKey).toBe('ai.posting.pdfProtected');

    component.fromPdf(pdfEvent(new File([new Uint8Array(5 * 1024 * 1024 + 1)], 'big.pdf')));
    expect(component.errorKey).toBe('ai.posting.pdfTooLarge');
  });

  it('says why the AI could not tailor the dossier', () => {
    const component = create();
    component.text.setValue('Mission Kafka');
    ai.reviewPostingDossier.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409,
      error: { message: 'The AI declined this request' } })));
    component.make();
    expect(component.errorKey).toBe('ai.errors.declined');
    expect(component.making).toBeFalse();
    expect(dialogRef.close).not.toHaveBeenCalled();
  });

  it('rewords the kept Word CV for the posting instead, and says why it cannot', () => {
    expect(create().keptWord).toBeFalse();
    TestBed.resetTestingModule();
    const component = create('Mon CV.docx');
    expect(component.keptWord).toBeTrue();
    const kept = { fileName: 'Mon CV.docx', changes: [] };
    ai.reviewKeptCv.and.returnValue(of(kept));
    component.rewordKept();
    expect(ai.reviewKeptCv).not.toHaveBeenCalled();
    component.text.setValue(' Mission Kafka. ');
    component.rewordKept();
    expect(ai.reviewKeptCv).toHaveBeenCalledWith({ posting: 'Mission Kafka.' });
    expect(dialogRef.close).toHaveBeenCalledWith({ kept });
    component.making = false;
    ai.reviewKeptCv.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409,
      error: { message: 'This Word CV has no paragraph long enough to reword' } })));
    component.rewordKept();
    expect(component.errorKey).toBe('ai.keptCv.noProse');
    expect(component.making).toBeFalse();
  });

  it('handles missing CV info, CV info load errors, and empty PDF selection', () => {
    ai = jasmine.createSpyObj('AiService', ['reviewPostingDossier', 'postingPdfText', 'reviewKeptCv']);
    dialogRef = jasmine.createSpyObj('MatDialogRef', ['close']);
    TestBed.configureTestingModule({
      imports: [PostingDossierDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: AiService, useValue: ai }, { provide: MatDialogRef, useValue: dialogRef },
        { provide: ProfileCvService, useValue: { info: () => of(null) } }]
    });
    const comp = TestBed.createComponent(PostingDossierDialogComponent).componentInstance;
    expect(comp.keptFile).toBeNull();
    expect(comp.keptWord).toBeFalse();

    const emptyInput = document.createElement('input');
    Object.defineProperty(emptyInput, 'files', { value: [] });
    comp.fromPdf({ target: emptyInput } as unknown as Event);
    expect(ai.postingPdfText).not.toHaveBeenCalled();

    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [PostingDossierDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: AiService, useValue: ai }, { provide: MatDialogRef, useValue: dialogRef },
        { provide: ProfileCvService, useValue: { info: () => throwError(() => new Error('down')) } }]
    });
    const compErr = TestBed.createComponent(PostingDossierDialogComponent).componentInstance;
    expect(compErr.keptFile).toBeNull();
  });
});
