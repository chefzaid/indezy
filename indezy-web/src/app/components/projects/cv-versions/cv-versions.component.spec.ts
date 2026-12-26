import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { Observable, Subject, of, throwError } from 'rxjs';
import { CvShare, CvVersion } from '../../../models';
import { CvVersionService } from '../../../services/cv-profile/cv-version.service';
import { CvShareService } from '../../../services/cv-profile/cv-share.service';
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
  let shares: jasmine.SpyObj<CvShareService>;

  function create(versions: CvVersion[] = [VERSION], links: Observable<CvShare[]> = of([])): {
    fixture: ComponentFixture<CvVersionsComponent>;
    component: CvVersionsComponent;
    element: () => HTMLElement;
  } {
    service = Object.assign(jasmine.createSpyObj<CvVersionService>('CvVersionService', ['list', 'dossier', 'remove', 'review', 'reviewed', 'rename']), { changed: new Subject<number>() });
    service.list.and.returnValue(of(versions));
    notifications = jasmine.createSpyObj('NotificationService', ['error', 'success', 'errorWithAction']);
    notifications.errorWithAction.and.returnValue(of(undefined));
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    dialog = jasmine.createSpyObj('MatDialog', ['open']);
    dialog.open.and.returnValue({ afterClosed: () => of(undefined) } as never);
    shares = jasmine.createSpyObj('CvShareService', ['list']);
    shares.list.and.returnValue(links);
    TestBed.configureTestingModule({
      imports: [CvVersionsComponent, TranslateModule.forRoot()],
      providers: [{ provide: CvVersionService, useValue: service }, { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }, { provide: MatDialog, useValue: dialog }, { provide: CvShareService, useValue: shares }]
    });
    const fixture = TestBed.createComponent(CvVersionsComponent);
    fixture.componentRef.setInput('projectId', 42);
    fixture.detectChanges();
    return { fixture, component: fixture.componentInstance, element: () => {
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

  it('renames a version in place, an empty label naming it by its headline, and keeps it as it was when that fails', () => {
    const flagged: CvVersion = { ...VERSION, changes: [{ kind: 'ITEM_ADDED', label: 'Architecte data', fields: [] }] };
    const { component, element } = create([flagged]);
    (element().querySelector('[data-cv-version-rename]') as HTMLButtonElement | null)?.click();
    component.startRename(flagged);
    expect(component.labelDraft).toBe('Sent to ESN Alpha');
    expect(element().querySelector('[data-cv-version-rename-form="3"]')).not.toBeNull();
    component.labelDraft = '  Sent to ESN Beta ';
    service.rename.and.returnValue(of({ ...VERSION, label: 'Sent to ESN Beta', changes: [] }));
    component.saveLabel(flagged);
    expect(service.rename).toHaveBeenCalledWith(42, 3, 'Sent to ESN Beta');
    expect(notifications.success).toHaveBeenCalledWith('cvVersions.renamed');
    expect(component.renaming).toBeNull();
    // Only the label changes: the version still says what changed in its facts.
    expect(component.versions[0].label).toBe('Sent to ESN Beta');
    expect(component.versions[0].changes?.length).toBe(1);
    expect(element().querySelector('[data-cv-version="3"] strong')?.textContent).toContain('Sent to ESN Beta');

    component.startRename(component.versions[0]);
    component.labelDraft = '  ';
    service.rename.and.returnValue(throwError(() => new Error('down')));
    component.saveLabel(component.versions[0]);
    expect(service.rename).toHaveBeenCalledWith(42, 3, null);
    expect(notifications.error).toHaveBeenCalledWith('cvVersions.renameError');
    expect(component.renaming).toBe(3);
    expect(component.isRenaming).toBeFalse();
    component.cancelRename();
    expect(component.renaming).toBeNull();
    expect(component.versions[0].label).toBe('Sent to ESN Beta');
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

  it('says who each version was shared with by link, and how often those links were opened, read in the background', () => {
    const link = (id: number, extra: Partial<CvShare>): CvShare => ({ id, profileId: null, profileName: null, recipient: 'ESN Beta', layout: 'NAMED',
      createdAt: '2026-11-28T08:00:00', expiresAt: '2026-12-05T08:00:00Z', revokedAt: null, active: true, openCount: 2, downloadCount: 1,
      lastOpenedAt: null, versionId: 3, projectId: 42, ...extra });
    const { component, element } = create([VERSION, { ...VERSION, id: 4 }], of([link(1, {}), link(2, { recipient: 'Recruiter', openCount: 1 }),
      link(3, { recipient: 'ESN Beta', downloadCount: 0 }), link(4, { versionId: 99 }), link(5, { versionId: null, profileId: 7 })]));
    expect(shares.list).toHaveBeenCalledWith(true);
    // Each recipient once, the openings and downloads of all its links added up; another version's and a profile's left out.
    expect(component.shared).toEqual({ 3: { recipients: 'ESN Beta, Recruiter', opens: 5, downloads: 2 } });
    const line = element().querySelector('[data-cv-version-shared="3"]')?.textContent ?? '';
    expect(line).toContain('cvVersions.sharedWith');
    expect(element().querySelector('[data-cv-version-shared="4"]')).toBeNull();
  });

  it('lists the versions as they are when their links cannot be read, and reads them again once one is shared', () => {
    const { component, element } = create([VERSION], throwError(() => new Error('down')));
    expect(component.shared).toEqual({});
    expect(element().querySelector('[data-cv-version]')).not.toBeNull();
    shares.list.and.returnValue(of([]));
    component.share(VERSION);
    expect(shares.list).toHaveBeenCalledTimes(2);
  });

  it('handles versioned rename, busy guard, 409 reload action, projectId changes, load/remove errors and named PDF download', () => {
    const versioned: CvVersion = { ...VERSION, version: 2 };
    const { fixture, component } = create([versioned]);

    // Named PDF download
    const link = document.createElement('a');
    spyOn(document, 'createElement').and.returnValue(link);
    spyOn(link, 'click');
    service.dossier.and.returnValue(of(new Blob(['%PDF'])));
    component.download(versioned, 'NAMED', 'PDF');
    expect(link.download).toBe('cv-version-2026-11-28.pdf');

    // Busy guard + versioned rename success
    const pendingRename = new Subject<CvVersion>();
    service.rename.and.returnValue(pendingRename);
    component.startRename(versioned);
    component.labelDraft = 'V2 Label';
    component.saveLabel(versioned);
    component.saveLabel(versioned);
    expect(service.rename).toHaveBeenCalledOnceWith(42, 3, 'V2 Label', 2);
    pendingRename.next({ ...versioned, label: 'V2 Label', version: 3 });
    pendingRename.complete();
    expect(component.versions[0].version).toBe(3);

    // 409 conflict triggers errorWithAction and reloads
    const reloadAction$ = new Subject<void>();
    notifications.errorWithAction.and.returnValue(reloadAction$);
    service.rename.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    component.startRename(component.versions[0]);
    component.labelDraft = 'Conflict';
    component.saveLabel(component.versions[0]);
    expect(notifications.errorWithAction).toHaveBeenCalledWith('errors.recordChangedMeanwhile', 'common.reload', 8000);
    reloadAction$.next();
    expect(component.renaming).toBeNull();
    expect(service.list).toHaveBeenCalledTimes(2);

    // remove cancelled and remove error
    confirm.confirm.and.returnValue(of(false));
    component.remove(versioned);
    expect(service.remove).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));
    service.remove.and.returnValue(throwError(() => new Error('down')));
    component.remove(versioned);
    expect(notifications.error).toHaveBeenCalledWith('cvVersions.error');

    // projectId change reloads and clears active rename; load error empties list
    component.startRename(versioned);
    service.list.and.returnValue(throwError(() => new Error('down')));
    fixture.componentRef.setInput('projectId', 99);
    fixture.detectChanges();
    expect(component.renaming).toBeNull();
    expect(component.versions).toEqual([]);

    // Null-label restore, startRename, and unversioned rename (response without version, keeping sibling versions untouched)
    const unlabeled: CvVersion = { ...VERSION, label: null, version: undefined };
    const sibling: CvVersion = { ...VERSION, id: 99, label: 'Sibling' };
    component.versions = [unlabeled, sibling];
    service.review.and.returnValue(of({
      headline: { before: 'Dev', after: 'Lead Kafka' }, summary: { before: null, after: null },
      skillsBefore: [], skills: [], missions: [], positions: []
    }));
    component.restore(unlabeled);
    expect(dialog.open.calls.mostRecent().args[1]?.data).toEqual(jasmine.objectContaining({ versionLabel: '' }));

    component.startRename(unlabeled);
    expect(component.labelDraft).toBe('');
    component.labelDraft = 'Fresh';
    service.rename.and.returnValue(of({ ...unlabeled, label: 'Fresh', version: undefined }));
    component.saveLabel(unlabeled);
    expect(component.versions[0].label).toBe('Fresh');
    expect(component.versions[1].label).toBe('Sibling');
  });
});
