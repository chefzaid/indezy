import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { HttpErrorResponse } from '@angular/common/http';
import { BehaviorSubject, Subject, of, throwError } from 'rxjs';
import { CvShareService } from '../../services/cv-profile/cv-share.service';
import { NotificationService } from '../../services/notification/notification.service';
import { SharedCvComponent } from './shared-cv.component';

describe('SharedCvComponent', () => {
  let service: jasmine.SpyObj<CvShareService>;
  let notifications: jasmine.SpyObj<NotificationService>;

  function create(fragment: string | null): { component: SharedCvComponent; element: HTMLElement } {
    service = jasmine.createSpyObj('CvShareService', ['open', 'dossier']);
    service.open.and.returnValue(of({ name: 'A. M.', headline: 'Lead Kafka', language: 'FR', layout: 'ANONYMOUS', expiresAt: '2026-12-05T08:00:00Z' }));
    notifications = jasmine.createSpyObj('NotificationService', ['error']);
    TestBed.configureTestingModule({
      imports: [SharedCvComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: ActivatedRoute, useValue: { snapshot: { fragment } } },
        { provide: CvShareService, useValue: service }, { provide: NotificationService, useValue: notifications }]
    });
    const fixture = TestBed.createComponent(SharedCvComponent);
    fixture.detectChanges();
    return { component: fixture.componentInstance, element: fixture.nativeElement as HTMLElement };
  }

  it('opens the CV the link shares, and downloads it named after whose it is', () => {
    const { component, element } = create(' secret ');
    expect(service.open).toHaveBeenCalledWith('secret');
    expect(element.querySelector('[data-shared-cv-name]')?.textContent).toContain('A. M.');
    const link = document.createElement('a');
    spyOn(document, 'createElement').and.returnValue(link);
    spyOn(link, 'click');
    service.dossier.and.returnValue(of(new Blob(['%PDF'])));
    component.download('DOCX');
    expect(service.dossier).toHaveBeenCalledWith('secret', 'DOCX');
    expect(link.download).toBe('cv-a-m.docx');
    component.togglePreview();
    expect(service.dossier).toHaveBeenCalledWith('secret', 'PDF', true);
    expect(component.previewUrl).not.toBeNull();
    service.dossier.and.returnValue(throwError(() => new Error('gone')));
    component.download('PDF');
    expect(notifications.error).toHaveBeenCalledWith('cvShares.page.downloadError');
  });

  it('says the link no longer opens, without a token or when it is refused', () => {
    expect(create(null).element.querySelector('[data-shared-cv-invalid]')).not.toBeNull();
    TestBed.resetTestingModule();
    service = jasmine.createSpyObj('CvShareService', ['open']);
    service.open.and.returnValue(throwError(() => new HttpErrorResponse({ status: 404 })));
    TestBed.configureTestingModule({
      imports: [SharedCvComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: ActivatedRoute, useValue: { snapshot: { fragment: 'old' } } }, { provide: CvShareService, useValue: service }]
    });
    const fixture = TestBed.createComponent(SharedCvComponent);
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-shared-cv-invalid]')).not.toBeNull();
  });

  it('says a link that could not be read failed, not that it no longer opens, and reads it again on Retry', () => {
    // The spies made, the link read again failing.
    create('secret');
    service.open.and.returnValue(throwError(() => new HttpErrorResponse({ status: 503 })));
    const fixture = TestBed.createComponent(SharedCvComponent);
    fixture.detectChanges();
    const page = fixture.nativeElement as HTMLElement;
    expect(page.querySelector('[data-shared-cv-failed]')).not.toBeNull();
    expect(page.querySelector('[data-shared-cv-invalid]')).toBeNull();

    service.open.and.returnValue(of({ name: 'A. M.', headline: null, language: 'FR', layout: 'ANONYMOUS', expiresAt: '2026-12-05T08:00:00Z' }));
    page.querySelector<HTMLButtonElement>('[data-shared-cv-failed] button')?.click();
    fixture.detectChanges();
    expect(page.querySelector('[data-shared-cv-name]')?.textContent).toContain('A. M.');
  });

  it('tracks fragment changes, toggles preview on/off, guards concurrent actions, and handles preview errors', () => {
    const fragment$ = new BehaviorSubject<string | null>('tok-1');
    service = jasmine.createSpyObj('CvShareService', ['open', 'dossier']);
    service.open.and.returnValue(of({ name: '!!!', headline: null, language: 'EN', layout: 'NAMED', expiresAt: '2026-12-05T08:00:00Z' }));
    notifications = jasmine.createSpyObj('NotificationService', ['error']);
    TestBed.configureTestingModule({
      imports: [SharedCvComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]),
        { provide: ActivatedRoute, useValue: { fragment: fragment$, snapshot: { fragment: 'tok-1' } } },
        { provide: CvShareService, useValue: service }, { provide: NotificationService, useValue: notifications }]
    });
    const fixture = TestBed.createComponent(SharedCvComponent);
    fixture.detectChanges();
    const comp = fixture.componentInstance;

    // Duplicate fragment emission is ignored
    expect(service.open).toHaveBeenCalledTimes(1);
    fragment$.next('tok-1');
    expect(service.open).toHaveBeenCalledTimes(1);

    // Download fallback filename 'cv' when name has no alphanumeric characters + busy guard
    const pending = new Subject<Blob>();
    service.dossier.and.returnValue(pending);
    comp.download('PDF');
    expect(comp.downloading).toBe('PDF');
    comp.download('DOCX'); // ignored while downloading
    expect(service.dossier).toHaveBeenCalledTimes(1);
    const link = document.createElement('a');
    spyOn(document, 'createElement').and.returnValue(link);
    spyOn(link, 'click');
    pending.next(new Blob(['%PDF'], { type: 'application/pdf' }));
    pending.complete();
    expect(link.download).toBe('cv-cv.pdf');
    expect(comp.downloading).toBeNull();

    // Preview with application/pdf blob, then toggle off
    const revokeSpy = spyOn(URL, 'revokeObjectURL');
    service.dossier.and.returnValue(of(new Blob(['%PDF'], { type: 'application/pdf' })));
    comp.togglePreview();
    expect(comp.previewUrl).not.toBeNull();
    comp.togglePreview();
    expect(comp.previewUrl).toBeNull();
    expect(revokeSpy).toHaveBeenCalled();

    // Preview error shows notification
    service.dossier.and.returnValue(throwError(() => new Error('preview failed')));
    comp.togglePreview();
    expect(comp.previewLoading).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('cvShares.page.downloadError');

    // Empty fragment clears shared state and skips guards
    fragment$.next('');
    expect(comp.shared).toBeNull();
    service.dossier.calls.reset();
    comp.download('PDF');
    comp.togglePreview();
    expect(service.dossier).not.toHaveBeenCalled();
  });
});
