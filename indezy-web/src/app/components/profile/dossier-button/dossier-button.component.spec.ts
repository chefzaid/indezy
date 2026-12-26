import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { HttpErrorResponse } from '@angular/common/http';
import { MatDialog } from '@angular/material/dialog';
import { of, throwError } from 'rxjs';
import { AiCvRewrite, CvProfile } from '../../../models';
import { AiService } from '../../../services/ai/ai.service';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { AiCvRewriteDialogComponent, CvReviewData } from '../../../shared/components/ai-cv-rewrite-dialog/ai-cv-rewrite-dialog.component';
import { DossierButtonComponent } from './dossier-button.component';
import { ProfileCvService } from '../../../services/profile-cv/profile-cv.service';
import { PostingDossierDialogComponent } from './posting-dossier-dialog.component';
import { KeptCvReviewData, KeptCvReviewDialogComponent } from '../../../shared/components/kept-cv-review-dialog/kept-cv-review-dialog.component';

const REWRITE = { headline: { before: null, after: null }, summary: { before: null, after: null }, skillsBefore: [], skills: [],
  missions: [], positions: [] } as AiCvRewrite;

describe('DossierButtonComponent', () => {
  let users: jasmine.SpyObj<UserManagementService>;
  let ai: jasmine.SpyObj<AiService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let dialog: jasmine.SpyObj<MatDialog>;
  let cvFiles: jasmine.SpyObj<ProfileCvService>;

  function create(projectId: number | null = null, offerId: number | null = null, closedWith: unknown = undefined): DossierButtonComponent {
    users = jasmine.createSpyObj('UserManagementService', ['downloadDossier']);
    ai = jasmine.createSpyObj('AiService', ['reviewDossier', 'reviewOfferDossier', 'reviewKeptCv']);
    notifications = jasmine.createSpyObj('NotificationService', ['error']);
    dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);
    cvFiles = jasmine.createSpyObj<ProfileCvService>('ProfileCvService', ['info']);
    cvFiles.info.and.returnValue(of(null));
    dialog.open.and.returnValue({ afterClosed: () => of(closedWith) } as never);
    TestBed.configureTestingModule({
      imports: [DossierButtonComponent, TranslateModule.forRoot()],
      providers: [{ provide: UserManagementService, useValue: users }, { provide: AiService, useValue: ai },
        { provide: NotificationService, useValue: notifications }, { provide: ProfileCvService, useValue: cvFiles }]
    });
    TestBed.overrideProvider(MatDialog, { useValue: dialog });
    const fixture = TestBed.createComponent(DossierButtonComponent);
    fixture.componentInstance.projectId = projectId;
    fixture.componentInstance.offerId = offerId;
    fixture.detectChanges();
    return fixture.componentInstance;
  }

  function reviewData(): CvReviewData {
    const [component, config] = dialog.open.calls.mostRecent().args;
    expect(component).toBe(AiCvRewriteDialogComponent);
    return config!.data as CvReviewData;
  }

  it('downloads the dossier chosen, named after its language and layout', () => {
    const component = create();
    const link = document.createElement('a');
    spyOn(document, 'createElement').and.returnValue(link);
    spyOn(link, 'click');
    users.downloadDossier.and.returnValue(of(new Blob(['%PDF'])));

    expect(component.choices.length).toBe(4);
    component.download('ANONYMOUS', 'EN');
    expect(users.downloadDossier).toHaveBeenCalledWith('ANONYMOUS', 'EN', 'PDF');
    expect(link.download).toBe('skills-profile-anonymous.pdf');
    component.download('NAMED', 'FR');
    expect(link.download).toBe('dossier-competences.pdf');
    // As an editable Word document.
    component.download('ANONYMOUS', 'FR', 'DOCX');
    expect(users.downloadDossier).toHaveBeenCalledWith('ANONYMOUS', 'FR', 'DOCX');
    expect(link.download).toBe('dossier-competences-anonymous.docx');
  });

  it('says when the dossier cannot be made', () => {
    const component = create();
    users.downloadDossier.and.returnValue(throwError(() => new Error('down')));
    component.download('NAMED', 'FR');
    expect(notifications.error).toHaveBeenCalledWith('profile.dossier.error');
  });

  it('has the AI tailor the dossier to an opportunity, then opens it to review', () => {
    const component = create(7);
    ai.reviewDossier.and.returnValue(of(REWRITE));
    component.tailor('EN');
    expect(ai.reviewDossier).toHaveBeenCalledWith(7, 'EN', false);
    expect(reviewData().tailored).toEqual({ rewrite: REWRITE, language: 'EN' });
    expect(reviewData().projectId).toBe(7);
    expect(component.busy).toBeFalse();
  });

  it('tailors it to a feed offer and hands on each file downloaded from the review', () => {
    const component = create(null, 5);
    ai.reviewOfferDossier.and.returnValue(of(REWRITE));
    const made = jasmine.createSpy('made');
    component.made.subscribe(made);
    component.tailor('FR');
    expect(ai.reviewOfferDossier).toHaveBeenCalledWith(5, 'FR', false);
    const file = new File(['%PDF'], 'dossier-competences-tailored.pdf');
    const reviewed = jasmine.createSpy('reviewed');
    component.reviewed.subscribe(reviewed);
    const wording = { headline: 'Lead', summary: null, skills: [], missions: [], positions: [] };
    reviewData().made!(file, wording, 'FR');
    expect(made).toHaveBeenCalledWith(file);
    expect(reviewed).toHaveBeenCalledWith({ wording, language: 'FR' });
  });

  it('says why the AI could not tailor the dossier', () => {
    const component = create(7);
    ai.reviewDossier.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'The AI declined this request' } })));
    component.tailor('FR');
    expect(component.busy).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('ai.errors.declined');
    expect(dialog.open).not.toHaveBeenCalled();
  });

  it('reviews the dossier tailored to a pasted posting once its dialog gives it back', () => {
    const component = create(null, null, { rewrite: REWRITE, language: 'FR' });
    component.tailorToPosting();
    expect(dialog.open.calls.first().args[0]).toBe(PostingDossierDialogComponent);
    expect(reviewData().tailored).toEqual({ rewrite: REWRITE, language: 'FR' });
  });

  it('reviews the kept Word CV reworded for a posting', () => {
    const kept = { fileName: 'Mon CV.docx', changes: [] };
    const component = create(null, null, { kept });
    component.tailorToPosting();
    const [dialogComponent, config] = dialog.open.calls.mostRecent().args;
    expect(dialogComponent).toBe(KeptCvReviewDialogComponent);
    expect((config!.data as KeptCvReviewData).review).toBe(kept);
  });

  it('reviews nothing when the posting dialog was closed', () => {
    const component = create();
    component.tailorToPosting();
    expect(dialog.open).toHaveBeenCalledTimes(1);
  });

  it('offers to tailor from the kept CV file once the menu opens, read once, and only for a tailored dossier', () => {
    const component = create(7);
    cvFiles.info.and.returnValue(of({ fileName: 'cv-alice.pdf' } as never));
    component.loadKeptFile();
    component.loadKeptFile();
    expect(cvFiles.info).toHaveBeenCalledTimes(1);
    expect(component.keptFile).toBe('cv-alice.pdf');
    ai.reviewDossier.and.returnValue(of(REWRITE));
    component.tailor('EN', true);
    expect(ai.reviewDossier).toHaveBeenCalledWith(7, 'EN', true);
    TestBed.resetTestingModule();
    const offer = create(null, 5);
    ai.reviewOfferDossier.and.returnValue(of(REWRITE));
    offer.tailor('FR', true);
    expect(ai.reviewOfferDossier).toHaveBeenCalledWith(5, 'FR', true);
    // Read again after an error; null CV info sets keptFile = null; never for the profile's own dossier.
    cvFiles.info.and.returnValue(of(null));
    offer.loadKeptFile();
    expect(offer.keptFile).toBeNull();
    (offer as unknown as { keptFileRead: boolean }).keptFileRead = false;
    cvFiles.info.and.returnValue(throwError(() => new Error('down')));
    offer.loadKeptFile();
    offer.loadKeptFile();
    expect(cvFiles.info).toHaveBeenCalledTimes(3);
    TestBed.resetTestingModule();
    const own = create();
    own.loadKeptFile();
    expect(cvFiles.info).not.toHaveBeenCalled();
  });

  it('rewords the kept Word CV for the opportunity or offer, and says why it cannot', () => {
    const component = create(4);
    cvFiles.info.and.returnValue(of({ fileName: 'Mon CV.docx' } as never));
    component.loadKeptFile();
    expect(component.keptWord).toBeTrue();
    const review = { fileName: 'Mon CV.docx', changes: [{ number: 1, before: 'Paie.', after: 'Paie Kafka.' }] };
    ai.reviewKeptCv.and.returnValue(of(review));
    const made = jasmine.createSpy('made');
    component.made.subscribe(made);

    component.rewordKeptCv();

    expect(ai.reviewKeptCv).toHaveBeenCalledWith({ projectId: 4 });
    const [dialogComponent, config] = dialog.open.calls.mostRecent().args;
    expect(dialogComponent).toBe(KeptCvReviewDialogComponent);
    const data = config!.data as KeptCvReviewData;
    expect(data.review).toBe(review);
    data.made!(new File(['x'], 'Mon CV-tailored.docx'));
    expect(made).toHaveBeenCalled();

    ai.reviewKeptCv.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409,
      error: { message: 'This Word CV has no paragraph long enough to reword' } })));
    component.rewordKeptCv();
    expect(notifications.error).toHaveBeenCalledWith('ai.keptCv.noProse');
    expect(component.busy).toBeFalse();

    TestBed.resetTestingModule();
    const offer = create(null, 7);
    ai.reviewKeptCv.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409,
      error: { message: 'Only a kept Word (.docx) CV is reworded in place' } })));
    offer.rewordKeptCv();
    expect(ai.reviewKeptCv).toHaveBeenCalledWith({ offerId: 7 });
    expect(notifications.error).toHaveBeenCalledWith('ai.keptCv.notWord');
    offer.keptFile = 'cv.pdf';
    expect(offer.keptWord).toBeFalse();
    TestBed.resetTestingModule();
    const own = create();
    own.rewordKeptCv();
    expect(ai.reviewKeptCv).not.toHaveBeenCalled();
    own.tailor('FR');
    expect(ai.reviewDossier).not.toHaveBeenCalled();
    expect(ai.reviewOfferDossier).not.toHaveBeenCalled();
  });

  it('loads active CV profiles on menu open and downloads individual profile dossiers', () => {
    const cvProfiles = jasmine.createSpyObj<CvProfileService>('CvProfileService', ['list', 'dossier']);
    const active = { id: 10, name: 'Java Architect', language: 'FR', isDefault: true, archived: false } as CvProfile;
    const punctuationOnly = { id: 11, name: '!!!', language: 'EN', isDefault: false, archived: false } as CvProfile;
    const archived = { id: 12, name: 'Old', language: 'FR', isDefault: false, archived: true } as CvProfile;
    cvProfiles.list.and.returnValue(of([active, punctuationOnly, archived]));

    const component = create();
    // Without CvProfileService provided (explicit null), downloadProfile is a safe no-op
    (component as unknown as { cvProfiles?: CvProfileService }).cvProfiles = undefined;
    component.downloadProfile(active);
    expect(cvProfiles.dossier).not.toHaveBeenCalled();

    TestBed.resetTestingModule();
    users = jasmine.createSpyObj('UserManagementService', ['downloadDossier']);
    ai = jasmine.createSpyObj('AiService', ['reviewDossier', 'reviewOfferDossier', 'reviewKeptCv']);
    notifications = jasmine.createSpyObj('NotificationService', ['error']);
    dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);
    cvFiles = jasmine.createSpyObj<ProfileCvService>('ProfileCvService', ['info']);
    TestBed.configureTestingModule({
      imports: [DossierButtonComponent, TranslateModule.forRoot()],
      providers: [
        { provide: UserManagementService, useValue: users },
        { provide: AiService, useValue: ai },
        { provide: NotificationService, useValue: notifications },
        { provide: ProfileCvService, useValue: cvFiles },
        { provide: CvProfileService, useValue: cvProfiles }
      ]
    });
    TestBed.overrideProvider(MatDialog, { useValue: dialog });
    const fixture = TestBed.createComponent(DossierButtonComponent);
    const withProfiles = fixture.componentInstance;

    withProfiles.loadKeptFile();
    expect(withProfiles.activeProfiles).toEqual([active, punctuationOnly]);

    // Ignores list errors silently
    cvProfiles.list.and.returnValue(throwError(() => new Error('offline')));
    withProfiles.loadKeptFile();
    expect(notifications.error).not.toHaveBeenCalled();

    // Downloads profile PDF with slugified filename and fallback 'cv'
    const link = document.createElement('a');
    spyOn(document, 'createElement').and.returnValue(link);
    spyOn(link, 'click');
    cvProfiles.dossier.and.returnValue(of(new Blob(['%PDF'])));
    withProfiles.downloadProfile(active);
    expect(cvProfiles.dossier).toHaveBeenCalledWith(10, 'NAMED', 'PDF');
    expect(link.download).toBe('cv-java-architect.pdf');

    withProfiles.downloadProfile(punctuationOnly);
    expect(link.download).toBe('cv-cv.pdf');

    // Reports error when profile dossier download fails
    cvProfiles.dossier.and.returnValue(throwError(() => new Error('down')));
    withProfiles.downloadProfile(active);
    expect(notifications.error).toHaveBeenCalledWith('profile.dossier.error');
    expect(withProfiles.busy).toBeFalse();
  });
});
