import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { AiService } from '../../../services/ai/ai.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { KeptCvReviewData, KeptCvReviewDialogComponent } from './kept-cv-review-dialog.component';

describe('KeptCvReviewDialogComponent', () => {
  const review = { fileName: 'Mon CV.docx', changes: [
    { number: 1, before: 'Développeur Java chez Azur.', after: 'Développeur Java et Kafka chez Azur.' },
    { number: 4, before: 'Refonte de la paie.', after: 'Refonte temps réel de la paie.' }] };

  function create(data: KeptCvReviewData = { review }) {
    const ai = jasmine.createSpyObj<AiService>('AiService', ['keptCvDocx']);
    const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['error']);
    const dialogRef = jasmine.createSpyObj<MatDialogRef<KeptCvReviewDialogComponent>>('MatDialogRef', ['close']);
    TestBed.configureTestingModule({
      imports: [KeptCvReviewDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: MAT_DIALOG_DATA, useValue: data },
        { provide: AiService, useValue: ai }, { provide: NotificationService, useValue: notifications }, { provide: MatDialogRef, useValue: dialogRef }]
    });
    const fixture = TestBed.createComponent(KeptCvReviewDialogComponent);
    fixture.detectChanges();
    return { fixture, component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement, ai, notifications, dialogRef };
  }

  it('shows each paragraph changed, and writes the ones kept as edited into the file', () => {
    const made = jasmine.createSpy('made');
    const { fixture, component, element, ai, dialogRef } = create({ review, made });
    expect(element.querySelectorAll('[data-kept-cv-paragraph]').length).toBe(2);
    expect(element.querySelector('[data-kept-cv-paragraph="1"] ins')?.textContent).toContain('Kafka');
    component.paragraphs[0].text = ' Développeur Java, Kafka, chez Azur. ';
    component.paragraphs[1].keep = false;
    fixture.detectChanges();
    expect(element.querySelector('[data-kept-cv-paragraph="4"] [data-kept-cv-diff]')).toBeNull();
    const click = spyOn(HTMLAnchorElement.prototype, 'click');
    ai.keptCvDocx.and.returnValue(of(new Blob(['docx'])));

    component.download();

    expect(ai.keptCvDocx).toHaveBeenCalledWith([{ number: 1, before: 'Développeur Java chez Azur.', text: 'Développeur Java, Kafka, chez Azur.' }]);
    expect(click).toHaveBeenCalled();
    expect(made.calls.mostRecent().args[0].name).toBe('Mon CV-tailored.docx');
    expect(dialogRef.close).toHaveBeenCalledWith(true);
  });

  it('downloads nothing without a paragraph kept, and says when the file changed or could not be written', () => {
    const { component, ai, notifications } = create();
    component.paragraphs.forEach(paragraph => paragraph.keep = false);
    component.download();
    expect(ai.keptCvDocx).not.toHaveBeenCalled();
    component.paragraphs[0].keep = true;
    ai.keptCvDocx.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.download();
    expect(notifications.error).toHaveBeenCalledWith('ai.keptCv.changed');
    expect(component.busy).toBeFalse();
    ai.keptCvDocx.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    component.download();
    expect(notifications.error).toHaveBeenCalledWith('ai.keptCv.downloadError');
  });

  it('says when the AI found nothing to reword', () => {
    const { element } = create({ review: { fileName: 'cv.docx', changes: [] } });
    expect(element.querySelector('[data-kept-cv-none]')).not.toBeNull();
    expect(element.querySelector('[data-kept-cv-download]')).toBeNull();
  });

  it('names a translation after its language and says when the CV held more than one translation takes', () => {
    const { element, component, ai } = create({ review: { ...review, cut: true }, language: 'EN' });
    expect(element.querySelector('[data-kept-cv-cut]')).not.toBeNull();
    const click = spyOn(HTMLAnchorElement.prototype, 'click');
    let name = '';
    click.and.callFake(function (this: HTMLAnchorElement) {
      name = this.download;
    });
    ai.keptCvDocx.and.returnValue(of(new Blob(['docx'])));
    component.download();
    expect(name).toBe('Mon CV-en.docx');
  });
});
