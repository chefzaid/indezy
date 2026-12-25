import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';
import { ProfileCv } from '../../../models';
import { NotificationService } from '../../../services/notification/notification.service';
import { ProfileCvService } from '../../../services/profile-cv/profile-cv.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ProfileCvCardComponent } from './profile-cv-card.component';
import { MatDialog } from '@angular/material/dialog';
import { AiService } from '../../../services/ai/ai.service';
import { KeptCvReviewData, KeptCvReviewDialogComponent } from '../../../shared/components/kept-cv-review-dialog/kept-cv-review-dialog.component';

describe('ProfileCvCardComponent', () => {
  let cvs: jasmine.SpyObj<ProfileCvService> & { changed: Subject<void> };
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let ai: jasmine.SpyObj<AiService>;
  let dialog: jasmine.SpyObj<MatDialog>;
  const kept: ProfileCv = { fileName: 'cv-alice.pdf', contentType: 'application/pdf', sizeBytes: 1200, keptAt: '2026-11-23T10:00:00' };

  function create(current: ProfileCv | null): { component: ProfileCvCardComponent; element: () => HTMLElement } {
    cvs = Object.assign(jasmine.createSpyObj('ProfileCvService', ['info', 'keep', 'download', 'remove']), { changed: new Subject<void>() });
    cvs.info.and.returnValue(of(current));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    ai = jasmine.createSpyObj<AiService>('AiService', ['translateKeptCv']);
    dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);
    TestBed.configureTestingModule({
      imports: [ProfileCvCardComponent, TranslateModule.forRoot()],
      providers: [{ provide: ProfileCvService, useValue: cvs }, { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }, { provide: AiService, useValue: ai }]
    });
    TestBed.overrideProvider(MatDialog, { useValue: dialog });
    const fixture = TestBed.createComponent(ProfileCvCardComponent);
    fixture.detectChanges();
    return { component: fixture.componentInstance, element: () => {
      fixture.detectChanges();
      return fixture.nativeElement as HTMLElement;
    } };
  }

  function picked(name: string): Event {
    const input = document.createElement('input');
    input.type = 'file';
    const files = new DataTransfer();
    files.items.add(new File(['%PDF'], name));
    input.files = files.files;
    return { target: input } as unknown as Event;
  }

  it('keeps a CV, saying when it is refused', () => {
    const { component, element } = create(null);
    expect(element().querySelector('[data-profile-cv-add]')).not.toBeNull();
    cvs.keep.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400 })));
    component.keep(picked('notes.txt'));
    expect(notifications.error).toHaveBeenCalledWith('profileCv.refused');
    cvs.keep.and.returnValue(throwError(() => new HttpErrorResponse({ status: 503 })));
    component.keep(picked('cv.pdf'));
    expect(notifications.error).toHaveBeenCalledWith('profileCv.keepError');
    cvs.keep.and.returnValue(of(kept));
    component.keep(picked('cv.pdf'));
    expect(notifications.success).toHaveBeenCalledWith('profileCv.kept');
    expect(element().querySelector('[data-profile-cv-kept]')?.textContent).toContain('cv-alice.pdf');
    // No file chosen: nothing is kept.
    component.keep({ target: document.createElement('input') } as unknown as Event);
    expect(cvs.keep).toHaveBeenCalledTimes(3);
  });

  it('downloads and removes the CV kept, and reads it again once the import keeps another', () => {
    const { component, element } = create(kept);
    cvs.download.and.returnValue(throwError(() => new Error('down')));
    component.download();
    expect(notifications.error).toHaveBeenCalledWith('profileCv.downloadError');

    confirm.confirm.and.returnValue(of(true));
    cvs.remove.and.returnValue(of(undefined));
    component.remove();
    expect(component.cv).toBeNull();
    expect(element().querySelector('[data-profile-cv-add]')).not.toBeNull();

    cvs.info.and.returnValue(of(kept));
    cvs.changed.next();
    expect(component.cv).toEqual(kept);
    cvs.info.and.returnValue(throwError(() => new Error('down')));
    component.reload();
    expect(component.cv).toBeNull();
  });

  it('translates a kept Word CV, offered for a Word file only', () => {
    expect(create(kept).element().querySelector('[data-profile-cv-translate]')).toBeNull();
    TestBed.resetTestingModule();
    const { component, element } = create({ ...kept, fileName: 'Mon CV.docx' });
    expect(element().querySelector('[data-profile-cv-translate]')).not.toBeNull();
    const review = { fileName: 'Mon CV.docx', changes: [{ number: 1, before: 'Compétences', after: 'Skills' }], cut: false };
    ai.translateKeptCv.and.returnValue(of(review));

    component.translateInto('EN');

    expect(ai.translateKeptCv).toHaveBeenCalledWith('EN');
    const [dialogComponent, config] = dialog.open.calls.mostRecent().args;
    expect(dialogComponent).toBe(KeptCvReviewDialogComponent);
    expect(config!.data as KeptCvReviewData).toEqual({ review, language: 'EN' });
    expect(component.busy).toBeFalse();
    ai.translateKeptCv.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'This Word CV has no text to translate' } })));
    component.translateInto('FR');
    expect(notifications.error).toHaveBeenCalledWith('ai.keptCv.noText');
    expect(component.busy).toBeFalse();

    // Guards translateInto while busy, downloads successfully (including fallback filename), and handles remove cancel/error
    component.busy = true;
    ai.translateKeptCv.calls.reset();
    component.translateInto('EN');
    expect(ai.translateKeptCv).not.toHaveBeenCalled();
    component.busy = false;

    const createUrl = spyOn(URL, 'createObjectURL').and.returnValue('blob:cv');
    const revokeUrl = spyOn(URL, 'revokeObjectURL');
    cvs.download.and.returnValue(of(new Blob(['%PDF'])));
    component.download();
    component.cv = null;
    component.download();
    expect(createUrl).toHaveBeenCalledTimes(2);
    expect(revokeUrl).toHaveBeenCalledTimes(2);

    confirm.confirm.and.returnValue(of(false));
    cvs.remove.calls.reset();
    component.remove();
    expect(cvs.remove).not.toHaveBeenCalled();

    confirm.confirm.and.returnValue(of(true));
    cvs.remove.and.returnValue(throwError(() => new Error('down')));
    component.remove();
    expect(notifications.error).toHaveBeenCalledWith('profileCv.removeError');
  });
});
