import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';
import { CvVersion } from '../../../models';
import { CvVersionService } from '../../../services/cv-profile/cv-version.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CvVersionsComponent } from './cv-versions.component';
import { CvShareDialogComponent } from '../../profile/cv-profiles/cv-share-dialog.component';

const VERSION: CvVersion = { id: 3, projectId: 42, label: 'Sent to ESN Alpha', language: 'FR', createdAt: '2026-11-28T10:00:00',
  wording: { headline: 'Lead Kafka', summary: null, skills: [], missions: [], positions: [] } };

describe('CvVersionsComponent', () => {
  let service: jasmine.SpyObj<CvVersionService> & { changed: Subject<number> };
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let dialog: jasmine.SpyObj<MatDialog>;

  function create(versions: CvVersion[] = [VERSION]): { component: CvVersionsComponent; element: () => HTMLElement } {
    service = Object.assign(jasmine.createSpyObj<CvVersionService>('CvVersionService', ['list', 'dossier', 'remove', 'review', 'reviewed']), { changed: new Subject<number>() });
    service.list.and.returnValue(of(versions));
    notifications = jasmine.createSpyObj('NotificationService', ['error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    TestBed.configureTestingModule({
      imports: [CvVersionsComponent, TranslateModule.forRoot()],
      providers: [{ provide: CvVersionService, useValue: service }, { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }, { provide: MatDialog, useValue: dialog }]
    });
    const fixture = TestBed.createComponent(CvVersionsComponent);
    fixture.componentRef.setInput('projectId', 42);
    fixture.detectChanges();
    return { component: fixture.componentInstance, element: () => {
      fixture.detectChanges();
      return fixture.nativeElement as HTMLElement;
    } };
  }

  it('lists the opportunity\'s versions, and reloads once one is kept from the review', () => {
    const { element } = create();
    expect(element().querySelector('[data-cv-version="3"]')?.textContent).toContain('Sent to ESN Alpha');
    service.changed.next(7);
    expect(service.list).toHaveBeenCalledTimes(1);
    service.changed.next(42);
    expect(service.list).toHaveBeenCalledTimes(2);
  });

  it('says what changed in the facts a version relies on, until it is marked as reviewed', () => {
    const flagged: CvVersion = { ...VERSION, changes: [{ kind: 'ITEM_CHANGED', label: 'Lead Kafka', fields: ['dates', 'stack'] },
      { kind: 'ITEM_ADDED', label: 'Architecte data', fields: [] }] };
    const { component, element } = create([flagged, { ...VERSION, id: 4, changes: [] }]);
    const review = element().querySelector('[data-cv-version-review="3"]');
    expect(review?.querySelectorAll('li').length).toBe(2);
    expect(review?.querySelector('li')?.textContent).toContain('cvVersions.changes.ITEM_CHANGED');
    expect(element().querySelector('[data-cv-version-review="4"]')).toBeNull();
    expect(component.fields(['dates', 'stack'])).toBe('cvProfiles.fields.dates, cvProfiles.fields.stack');

    service.reviewed.and.returnValue(of({ ...VERSION, changes: [] }));
    (element().querySelector('[data-cv-version-reviewed="3"]') as HTMLButtonElement).click();
    expect(service.reviewed).toHaveBeenCalledWith(42, 3);
    expect(service.list).toHaveBeenCalledTimes(2);
    service.reviewed.and.returnValue(throwError(() => new Error('down')));
    component.markReviewed(flagged);
    expect(notifications.error).toHaveBeenCalledWith('cvVersions.reviewError');
  });

  it('shows nothing without a version', () => {
    expect(create([]).element().querySelector('[data-cv-versions]')).toBeNull();
  });

  it('downloads a version named after its date, and deletes one once confirmed', () => {
    const { component } = create();
    const link = document.createElement('a');
    spyOn(document, 'createElement').and.returnValue(link);
    spyOn(link, 'click');
    service.dossier.and.returnValue(of(new Blob(['%PDF'])));
    component.download(VERSION, 'ANONYMOUS', 'DOCX');
    expect(service.dossier).toHaveBeenCalledWith(42, 3, 'ANONYMOUS', 'DOCX');
    expect(link.download).toBe('cv-version-2026-11-28-anonymous.docx');
    service.dossier.and.returnValue(throwError(() => new Error('down')));
    component.download(VERSION, 'NAMED', 'PDF');
    expect(notifications.error).toHaveBeenCalledWith('profile.dossier.error');

    confirm.confirm.and.returnValue(of(true));
    service.remove.and.returnValue(of(undefined));
    component.remove(VERSION);
    expect(service.remove).toHaveBeenCalledWith(42, 3);
  });

  it('opens a version in the review again, under its label, against the profile as it is now', () => {
    const { component } = create();
    const rewrite = { headline: { before: 'Dev', after: 'Lead Kafka' }, summary: { before: null, after: null }, skillsBefore: [], skills: [], missions: [],
      positions: [] };
    service.review.and.returnValue(of(rewrite));
    component.restore(VERSION);
    expect(service.review).toHaveBeenCalledWith(42, 3);
    expect(dialog.open.calls.mostRecent().args[1]?.data).toEqual({ tailored: { rewrite, language: 'FR' }, projectId: 42, versionLabel: 'Sent to ESN Alpha' });
    service.review.and.returnValue(throwError(() => new Error('down')));
    component.restore(VERSION);
    expect(notifications.error).toHaveBeenCalledWith('cvVersions.loadError');
  });

  it('compares a version with the one kept before it, or after it for the first one', () => {
    const older = { ...VERSION, id: 2, label: null };
    const { component, element } = create([VERSION, older]);
    expect(element().querySelector('[data-cv-version-compare]')).toBeNull();
    component.compare(VERSION);
    expect(dialog.open.calls.mostRecent().args[1]?.data).toEqual(jasmine.objectContaining({ left: 2, right: 3 }));
    component.compare(older);
    expect(dialog.open.calls.mostRecent().args[1]?.data).toEqual(jasmine.objectContaining({ left: 3, right: 2 }));
    dialog.open.calls.reset();
    component.versions = [VERSION];
    component.compare(VERSION);
    expect(dialog.open).not.toHaveBeenCalled();
  });

  it('shares a version through a link of its own, named by its label, else its headline, else as a tailored dossier', () => {
    const { component } = create();
    component.share(VERSION);
    expect(dialog.open).toHaveBeenCalledWith(CvShareDialogComponent, jasmine.objectContaining({ data: { name: 'Sent to ESN Alpha', cv: { versionId: 3 } } }));
    component.share({ ...VERSION, label: null });
    expect(dialog.open.calls.mostRecent().args[1]?.data).toEqual({ name: 'Lead Kafka', cv: { versionId: 3 } });
    component.share({ ...VERSION, label: null, wording: { ...VERSION.wording, headline: null } });
    expect(dialog.open.calls.mostRecent().args[1]?.data).toEqual({ name: 'cvVersions.untitled', cv: { versionId: 3 } });
  });
});
