import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CvProfile, CvProfileSources } from '../../../models';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { CvProfileDialogComponent, PREVIEW_MAX_PAGES } from './cv-profile-dialog.component';

const SOURCES: CvProfileSources = { headline: 'Développeuse Java', summary: 'Dix ans de Java.', skills: ['Java', 'Kafka', 'Angular'],
  missions: [{ id: 10, title: 'Lead Kafka', description: 'Flux.' }, { id: 11, title: 'Dev Angular', description: 'Front.' }],
  positions: [{ id: 20, title: 'Développeuse', description: 'Paie.' }] };

describe('CvProfileDialogComponent', () => {
  let service: jasmine.SpyObj<CvProfileService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let dialogRef: jasmine.SpyObj<MatDialogRef<CvProfileDialogComponent, boolean>>;

  let fixture: ComponentFixture<CvProfileDialogComponent>;

  function create(profile?: CvProfile): CvProfileDialogComponent {
    service = jasmine.createSpyObj('CvProfileService', ['sources', 'create', 'update', 'preview']);
    service.sources.and.returnValue(of(SOURCES));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    dialogRef = jasmine.createSpyObj('MatDialogRef', ['close']);
    TestBed.configureTestingModule({
      imports: [CvProfileDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: CvProfileService, useValue: service }, { provide: NotificationService, useValue: notifications },
        { provide: MatDialogRef, useValue: dialogRef }, { provide: MAT_DIALOG_DATA, useValue: { profile } }]
    });
    fixture = TestBed.createComponent(CvProfileDialogComponent);
    fixture.detectChanges();
    return fixture.componentInstance;
  }

  function rows(component: CvProfileDialogComponent, key: string) {
    return component.groups.find(group => group.key === key)!.rows;
  }

  it('starts from the profile as it is: everything shown, nothing set', () => {
    const component = create();
    component.name = ' Backend ';
    expect(component.details()).toEqual({ name: 'Backend', language: 'FR', headline: null, summary: null, skills: null, missions: null, positions: null,
      style: 'CLASSIC', accent: null, photo: false, availability: null, dailyRate: null });
  });

  it('states the availability and the daily rate under the headline, a rate out of range not saved', () => {
    const component = create({ id: 3, name: 'Backend', isDefault: false, language: 'FR', headline: null, summary: null, skills: null, missions: null,
      positions: null, updatedAt: null, availability: 'Dès le 5 janvier', dailyRate: 650 } as CvProfile);
    expect(component.details()).toEqual(jasmine.objectContaining({ availability: 'Dès le 5 janvier', dailyRate: 650 }));
    component.availability = '  ';
    component.dailyRate = null;
    expect(component.details()).toEqual(jasmine.objectContaining({ availability: null, dailyRate: null }));
    for (const wrong of [0, 10001, 650.5]) {
      component.dailyRate = wrong;
      expect(component.rateInvalid).withContext(String(wrong)).toBeTrue();
    }
    service.update.and.returnValue(of({} as CvProfile));
    component.save();
    expect(service.update).not.toHaveBeenCalled();
    component.dailyRate = 700;
    expect(component.rateInvalid).toBeFalse();
    component.save();
    expect(service.update).toHaveBeenCalledWith(3, jasmine.objectContaining({ dailyRate: 700, availability: null }));
  });

  it('shows the photo on the named dossier once ticked, kept as the profile had it', () => {
    const component = create({ id: 3, name: 'Backend', isDefault: false, language: 'FR', headline: null, summary: null, skills: null, missions: null,
      positions: null, updatedAt: null, photo: true } as CvProfile);
    expect(component.photo).toBeTrue();
    expect(component.details().photo).toBeTrue();
    component.photo = false;
    expect(component.details().photo).toBeFalse();
  });

  it('keeps what is left out, the order and the wording chosen', () => {
    const component = create();
    component.name = 'Backend';
    rows(component, 'skills')[2].shown = false;
    component.move(rows(component, 'skills'), 1, -1);
    rows(component, 'missions')[1].shown = false;
    rows(component, 'missions')[0].text = ' Flux de paie. ';

    expect(component.details()).toEqual(jasmine.objectContaining({ skills: ['Kafka', 'Java'], missions: [{ id: 10, text: 'Flux de paie.' }],
      positions: null }));
    service.create.and.returnValue(of({} as CvProfile));
    component.save();
    expect(service.create).toHaveBeenCalled();
    expect(dialogRef.close).toHaveBeenCalledWith(true);
  });

  it('shows a profile\'s choices first, in its order, the rest unticked, and saves it in place', () => {
    const component = create({ id: 3, name: 'Front', isDefault: false, language: 'EN', headline: 'Angular', summary: null, skills: ['Angular'],
      missions: [{ id: 11, text: 'Front Angular.' }], positions: null, updatedAt: null });
    expect(rows(component, 'skills').map(row => [row.label, row.shown])).toEqual([['Angular', true], ['Java', false], ['Kafka', false]]);
    expect(rows(component, 'missions').map(row => [row.id, row.shown, row.text])).toEqual([[11, true, 'Front Angular.'], [10, false, '']]);
    service.update.and.returnValue(throwError(() => new Error('down')));
    component.save();
    expect(service.update).toHaveBeenCalledWith(3, jasmine.objectContaining({ name: 'Front', language: 'EN', headline: 'Angular' }));
    expect(notifications.error).toHaveBeenCalledWith('cvProfiles.saveError');
    expect(dialogRef.close).not.toHaveBeenCalled();
    service.update.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.save();
    expect(notifications.error).toHaveBeenCalledWith('cvProfiles.limit');
    service.update.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'This record changed meanwhile: reload it and try again' } })));
    component.save();
    expect(notifications.error).toHaveBeenCalledWith('errors.recordChangedMeanwhile', 8000);
  });

  it('closes when the profile cannot be read', () => {
    service = jasmine.createSpyObj('CvProfileService', ['sources']);
    TestBed.configureTestingModule({
      imports: [CvProfileDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: CvProfileService, useValue: { sources: () => throwError(() => new Error('down')) } },
        { provide: NotificationService, useValue: jasmine.createSpyObj('NotificationService', ['error']) },
        { provide: MatDialogRef, useValue: jasmine.createSpyObj('MatDialogRef', ['close']) }, { provide: MAT_DIALOG_DATA, useValue: null }]
    });
    const fixture = TestBed.createComponent(CvProfileDialogComponent);
    fixture.detectChanges();
    expect(TestBed.inject(MatDialogRef).close).toHaveBeenCalledWith(false);
  });

  it('previews the dossier as set now, in the layout and colour chosen, before saving, page by page', () => {
    const component = create();
    spyOn(URL, 'createObjectURL').and.returnValue('blob:preview');
    const revoke = spyOn(URL, 'revokeObjectURL');
    service.preview.and.returnValue(of({ image: new Blob(['png']), pages: 1 }));
    component.name = 'Backend';
    component.style = 'MODERN';
    component.accent = '#1A73E8';
    component.preview();
    expect(service.preview).toHaveBeenCalledOnceWith(jasmine.objectContaining({ name: 'Backend', style: 'MODERN', accent: '#1A73E8' }), 'NAMED');
    expect(component.previewUrls.length).toBe(1);
    expect(component.previewPages).toBe(1);

    // A longer dossier: its first pages each drawn, those beyond said.
    service.preview.calls.reset();
    service.preview.and.callFake((_details, _layout, page = 1) => of({ image: new Blob(['png ' + page]), pages: 9 }));
    component.preview();
    expect(revoke).toHaveBeenCalledWith('blob:preview');
    expect(service.preview.calls.allArgs().map(args => args[2] ?? 1)).toEqual([1, 2, 3, 4, 5, 6]);
    expect(component.previewUrls.length).toBe(PREVIEW_MAX_PAGES);
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelectorAll('[data-cv-profile-preview-page]').length).toBe(PREVIEW_MAX_PAGES);
    expect(element.querySelector('[data-cv-profile-preview-page="2"]')?.getAttribute('alt')).toBeTruthy();
    expect(element.querySelector('[data-cv-profile-preview-more]')).not.toBeNull();

    service.preview.and.returnValue(throwError(() => new Error('down')));
    component.preview();
    expect(notifications.error).toHaveBeenCalledWith('cvProfiles.previewError');
    component.ngOnDestroy();
    expect(component.previewUrls).toEqual([]);
  });

  it('handles section toggles, version, anonymous preview, move bounds, and save/preview guards', () => {
    const component = create({
      id: 9, name: 'Anon', isDefault: false, language: 'FR', headline: null, summary: null,
      skills: null, missions: null, positions: null, updatedAt: null,
      showSummary: false, showEducation: false, showCertifications: false, showLanguages: false, version: 4
    } as CvProfile);

    expect(component.showSummary).toBeFalse();
    expect(component.showEducation).toBeFalse();
    expect(component.showCertifications).toBeFalse();
    expect(component.showLanguages).toBeFalse();
    expect(component.details()).toEqual(jasmine.objectContaining({
      showSummary: false, showEducation: false, showCertifications: false, showLanguages: false, version: 4
    }));

    // Toggling section back on still sends the explicit boolean because profile started false
    component.showSummary = true;
    component.showEducation = true;
    component.showCertifications = true;
    component.showLanguages = true;
    expect(component.details()).toEqual(jasmine.objectContaining({
      showSummary: true, showEducation: true, showCertifications: true, showLanguages: true
    }));

    // Out-of-bounds move is a safe no-op
    const skillRows = rows(component, 'skills');
    const before = skillRows.map(r => r.key);
    component.move(skillRows, 0, -1);
    component.move(skillRows, skillRows.length - 1, 1);
    expect(skillRows.map(r => r.key)).toEqual(before);

    // Anonymous preview with blank name falls back to '—'; guard blocks duplicate preview
    spyOn(URL, 'createObjectURL').and.returnValue('blob:anon');
    service.preview.and.returnValue(of({ image: new Blob(['png']), pages: 1 }));
    component.name = '   ';
    component.previewLayout = 'ANONYMOUS';
    component.preview();
    expect(service.preview).toHaveBeenCalledWith(jasmine.objectContaining({ name: '—' }), 'ANONYMOUS');

    service.preview.calls.reset();
    component.previewing = true;
    component.preview();
    expect(service.preview).not.toHaveBeenCalled();

    // Save guard blocks blank name
    component.save();
    expect(service.update).not.toHaveBeenCalled();
  });

  it('handles null source titles, stale chosen ids, dirty close guard, and null-body 409 conflicts', () => {
    const sparseSources: CvProfileSources = {
      headline: null, summary: null, skills: ['Java'],
      missions: [{ id: 10, title: null as unknown as string, description: null }],
      positions: []
    };
    const backdropClick = new Subject<MouseEvent>();
    const keydownEvents = new Subject<KeyboardEvent>();
    const afterClosed = new Subject<boolean | undefined>();
    const confirmDialog = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
    confirmDialog.confirm.and.returnValue(of(false));
    service = jasmine.createSpyObj('CvProfileService', ['sources', 'create', 'update', 'preview']);
    service.sources.and.returnValue(of(sparseSources));
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    dialogRef = Object.assign(Object.create(MatDialogRef.prototype), {
      disableClose: false,
      close: jasmine.createSpy('close'),
      backdropClick: () => backdropClick.asObservable(),
      keydownEvents: () => keydownEvents.asObservable(),
      afterClosed: () => afterClosed.asObservable()
    }) as jasmine.SpyObj<MatDialogRef<CvProfileDialogComponent, boolean>>;
    TestBed.configureTestingModule({
      imports: [CvProfileDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: CvProfileService, useValue: service },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirmDialog },
        { provide: MatDialogRef, useValue: dialogRef },
        {
          provide: MAT_DIALOG_DATA,
          useValue: {
            profile: {
              id: 5, name: 'Sparse', isDefault: false, language: 'FR', headline: null, summary: null,
              skills: ['DeletedSkill', 'Java'],
              missions: [{ id: 10, text: null }, { id: 999, text: 'Gone' }],
              positions: null, updatedAt: null
            } as CvProfile
          }
        }
      ]
    });
    fixture = TestBed.createComponent(CvProfileDialogComponent);
    fixture.detectChanges();
    const component = fixture.componentInstance;

    expect(rows(component, 'missions')[0].label).toBe('—');
    expect(rows(component, 'skills').map(r => r.label)).toEqual(['Java']);

    // Unmodified dialog closes cleanly on backdrop click without prompting
    backdropClick.next(new MouseEvent('click'));
    expect(confirmDialog.confirm).not.toHaveBeenCalled();
    expect(dialogRef.close).toHaveBeenCalledTimes(1);

    // Dirty dialog prompts before closing
    component.name = 'Changed';
    backdropClick.next(new MouseEvent('click'));
    expect(confirmDialog.confirm).toHaveBeenCalledTimes(1);
    expect(dialogRef.close).toHaveBeenCalledTimes(1);

    // 409 with null error body maps to cvProfiles.limit
    service.update.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: null })));
    component.save();
    expect(notifications.error).toHaveBeenCalledWith('cvProfiles.limit');

    // details() handles customized row with undefined text and missing groups gracefully
    const missionRows = rows(component, 'missions');
    missionRows[0].text = undefined as unknown as string;
    component.groups.find(g => g.key === 'missions')!.rows.push({ key: 'mission-2', id: 2, label: 'Hidden', shown: false, text: '' });
    expect(component.details().missions).toEqual([{ id: 10, text: null }]);
    component.groups = [];
    expect(component.details().skills).toEqual([]);
    afterClosed.complete();
  });
});
