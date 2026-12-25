import { CvVersionService } from '../../../services/cv-profile/cv-version.service';
import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { Clipboard } from '@angular/cdk/clipboard';
import { Router, provideRouter } from '@angular/router';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { CvProfile, ProjectAttachment, ProjectDto, ProjectNote } from '../../../models';
import { AiService } from '../../../services/ai/ai.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { OfferService } from '../../../services/offer/offer.service';
import { ProjectService } from '../../../services/project/project.service';
import { ProjectAttachmentService } from '../../../services/project/project-attachment.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { OfferPackComponent } from './offer-pack.component';

describe('OfferPackComponent', () => {
  let ai: jasmine.SpyObj<AiService>;
  let offers: jasmine.SpyObj<OfferService>;
  let projects: jasmine.SpyObj<ProjectService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let attachments: jasmine.SpyObj<ProjectAttachmentService>;
  const pack = { subject: 'Candidature Lead Kotlin', message: 'Bonjour,', screening: [{ question: 'Disponibilité', answer: 'Dès janvier.' }],
    rate: 620, rateReasons: ['Kotlin rare'] };

  let cvProfiles: jasmine.SpyObj<CvProfileService>;
  let cvVersions: jasmine.SpyObj<CvVersionService>;

  function create(closest: CvProfile | null = null) {
    cvProfiles = jasmine.createSpyObj('CvProfileService', ['closestToOffer', 'dossier']);
    cvProfiles.closestToOffer.and.returnValue(of(closest));
    cvVersions = jasmine.createSpyObj('CvVersionService', ['create']);
    ai = jasmine.createSpyObj('AiService', ['applicationPack']);
    attachments = jasmine.createSpyObj('ProjectAttachmentService', ['upload']);
    offers = jasmine.createSpyObj('OfferService', ['importOffer']);
    projects = jasmine.createSpyObj('ProjectService', ['addProjectNote']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    const clipboard = jasmine.createSpyObj('Clipboard', ['copy']);
    clipboard.copy.and.returnValue(true);
    TestBed.configureTestingModule({
      imports: [OfferPackComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }, { provide: AiService, useValue: ai },
        { provide: OfferService, useValue: offers }, { provide: ProjectService, useValue: projects },
        { provide: NotificationService, useValue: notifications }, { provide: Clipboard, useValue: clipboard },
        { provide: ProjectAttachmentService, useValue: attachments }, { provide: UserManagementService, useValue: {} },
        { provide: CvProfileService, useValue: cvProfiles }, { provide: CvVersionService, useValue: cvVersions }]
    });
    const fixture = TestBed.createComponent(OfferPackComponent);
    fixture.componentRef.setInput('offerId', 5);
    fixture.detectChanges();
    return fixture;
  }

  it('prepares the pack for the channel chosen, copies it and adds the offer with the pack in its journal', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    ai.applicationPack.and.returnValue(of(pack));
    component.channel.setValue('MALT');
    component.prepare();
    expect(ai.applicationPack).toHaveBeenCalledWith(5, 'MALT', 'FR');
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Dès janvier.');
    component.message.setValue('Bonjour, je suis disponible.');
    component.copy();
    expect(notifications.success).toHaveBeenCalledWith('ai.pack.copied');

    offers.importOffer.and.returnValue(of({ id: 42 } as ProjectDto));
    projects.addProjectNote.and.returnValue(of({ id: 1 } as ProjectNote));
    component.addToPipeline();
    expect(offers.importOffer).toHaveBeenCalledWith(5, { askedDailyRate: 620 });
    const note = projects.addProjectNote.calls.mostRecent().args[1];
    expect(note).toContain('Bonjour, je suis disponible.');
    expect(note).toContain('- **Disponibilité** Dès janvier.');
    expect(navigate).toHaveBeenCalledWith(['/projects', 42]);
  });

  it('says why the pack could not be prepared or the offer added', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    component.addToPipeline();
    expect(offers.importOffer).not.toHaveBeenCalled();
    ai.applicationPack.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409, error: { message: 'AI is not available yet' } })));
    component.prepare();
    expect(notifications.error).toHaveBeenCalledWith('ai.errors.unavailable');
    ai.applicationPack.and.returnValue(of({ ...pack, subject: '', screening: [], rate: 0 }));
    component.prepare();
    offers.importOffer.and.returnValue(throwError(() => new Error('down')));
    component.addToPipeline();
    expect(notifications.error).toHaveBeenCalledWith('ai.pack.addError');
    expect(component.adding).toBeFalse();
  });

  it('attaches the dossier tailored to the offer to the opportunity it becomes', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    ai.applicationPack.and.returnValue(of(pack));
    component.prepare();
    const dossier = new File(['%PDF'], 'dossier-competences-tailored.pdf', { type: 'application/pdf' });
    component.dossier = dossier;
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-offer-pack-dossier]')).not.toBeNull();
    offers.importOffer.and.returnValue(of({ id: 42 } as ProjectDto));
    projects.addProjectNote.and.returnValue(of({ id: 1 } as ProjectNote));
    attachments.upload.and.returnValue(of({ id: 3 } as ProjectAttachment));

    component.addToPipeline();
    expect(attachments.upload).toHaveBeenCalledWith(42, dossier, undefined);
    expect(notifications.success).toHaveBeenCalledWith('ai.pack.added');

    // The opportunity is added even when the dossier could not be attached; it says so.
    attachments.upload.and.returnValue(throwError(() => new Error('too large')));
    component.addToPipeline();
    expect(notifications.error).toHaveBeenCalledWith('ai.pack.attachError');
    expect(cvVersions.create).not.toHaveBeenCalled();
  });

  it('keeps the tailored dossier\'s wording as a CV version of the opportunity, labelled with the channel', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    ai.applicationPack.and.returnValue(of(pack));
    component.prepare();
    const wording = { headline: 'Lead Kotlin', summary: null, skills: [], missions: [], positions: [] };
    component.dossier = new File(['%PDF'], 'dossier-competences-tailored.pdf', { type: 'application/pdf' });
    component.tailoring = { wording, language: 'EN' };
    offers.importOffer.and.returnValue(of({ id: 42 } as ProjectDto));
    projects.addProjectNote.and.returnValue(of({ id: 1 } as ProjectNote));
    attachments.upload.and.returnValue(of({ id: 3 } as ProjectAttachment));
    cvVersions.create.and.returnValue(of({ id: 9, projectId: 42, label: 'x', language: 'EN', createdAt: '2026-11-28T10:00:00', wording }));

    component.addToPipeline();
    expect(cvVersions.create).toHaveBeenCalledWith(42, wording, 'EN', 'ai.pack.channels.ESN_EMAIL');
    expect(notifications.success).toHaveBeenCalledWith('ai.pack.added');

    // The opportunity is added even when the version could not be kept; it says so.
    cvVersions.create.and.returnValue(throwError(() => new Error('full')));
    component.addToPipeline();
    expect(notifications.error).toHaveBeenCalledWith('ai.pack.versionError');
  });

  it('offers the CV profile closest to the offer and attaches it when no dossier was tailored', () => {
    const fixture = create({ id: 4, name: 'Backend Kafka' } as CvProfile);
    const component = fixture.componentInstance;
    expect(cvProfiles.closestToOffer).toHaveBeenCalledWith(5);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-offer-pack-cv]')).not.toBeNull();
    spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    ai.applicationPack.and.returnValue(of(pack));
    component.prepare();
    cvProfiles.dossier.and.returnValue(of(new Blob(['%PDF'])));
    offers.importOffer.and.returnValue(of({ id: 42 } as ProjectDto));
    projects.addProjectNote.and.returnValue(of({ id: 1 } as ProjectNote));
    attachments.upload.and.returnValue(of({ id: 3 } as ProjectAttachment));

    component.addToPipeline();
    expect(cvProfiles.dossier).toHaveBeenCalledWith(4, 'NAMED', 'PDF');
    expect((attachments.upload.calls.mostRecent().args[1] as File).name).toBe('cv-backend-kafka.pdf');
    // Kept as the profile's dossier, so that the application counts for it.
    expect(attachments.upload.calls.mostRecent().args[2]).toBe(4);
    expect(notifications.success).toHaveBeenCalledWith('ai.pack.added');
  });

  it('downloads the CV profile closest to the offer, and says when it cannot', () => {
    const fixture = create({ id: 4, name: 'Backend Kafka' } as CvProfile);
    fixture.detectChanges();
    spyOn(URL, 'createObjectURL').and.returnValue('blob:cv');
    spyOn(URL, 'revokeObjectURL');
    let downloaded = '';
    spyOn(HTMLAnchorElement.prototype, 'click').and.callFake(function (this: HTMLAnchorElement) {
      downloaded = this.download;
    });
    cvProfiles.dossier.and.returnValue(of(new Blob(['%PDF'])));
    (fixture.nativeElement.querySelector('[data-offer-pack-cv-download]') as HTMLButtonElement).click();
    expect(cvProfiles.dossier).toHaveBeenCalledWith(4, 'NAMED', 'PDF');
    expect(downloaded).toBe('cv-backend-kafka.pdf');

    cvProfiles.dossier.and.returnValue(throwError(() => new Error('down')));
    fixture.componentInstance.downloadClosest();
    expect(notifications.error).toHaveBeenCalledWith('profile.dossier.error');
  });

  it('supports preparing and saving an application pack directly on a pipeline project', () => {
    const projectAi = jasmine.createSpyObj('AiService', ['applicationPack', 'projectApplicationPack']);
    const projectCvProfiles = jasmine.createSpyObj('CvProfileService', ['closestToOffer', 'closestToProject', 'dossier']);
    const projectSvc = jasmine.createSpyObj('ProjectService', ['addProjectNote']);
    const attachSvc = jasmine.createSpyObj('ProjectAttachmentService', ['upload']);
    const versionSvc = jasmine.createSpyObj('CvVersionService', ['create']);
    const notifSvc = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    projectCvProfiles.closestToProject.and.returnValue(of(null));
    projectAi.projectApplicationPack.and.returnValue(of(pack));
    projectSvc.addProjectNote.and.returnValue(of({ id: 1 } as ProjectNote));

    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [OfferPackComponent, TranslateModule.forRoot()],
      providers: [
        { provide: AiService, useValue: projectAi },
        { provide: OfferService, useValue: jasmine.createSpyObj('OfferService', ['importOffer']) },
        { provide: ProjectService, useValue: projectSvc },
        { provide: ProjectAttachmentService, useValue: attachSvc },
        { provide: CvProfileService, useValue: projectCvProfiles },
        { provide: CvVersionService, useValue: versionSvc },
        { provide: NotificationService, useValue: notifSvc },
        { provide: Router, useValue: jasmine.createSpyObj('Router', ['navigate']) }
      ]
    });
    const f = TestBed.createComponent(OfferPackComponent);
    f.componentInstance.projectId = 77;
    let emitted = false;
    f.componentInstance.saved.subscribe(() => emitted = true);
    f.detectChanges();

    expect(projectCvProfiles.closestToProject).toHaveBeenCalledWith(77);
    f.componentInstance.prepare();
    expect(projectAi.projectApplicationPack).toHaveBeenCalledWith(77, 'ESN_EMAIL', 'FR');
    f.componentInstance.addToPipeline();
    expect(projectSvc.addProjectNote).toHaveBeenCalledWith(77, jasmine.any(String));
    expect(notifSvc.success).toHaveBeenCalledWith('ai.pack.savedToProject');
    expect(emitted).toBeTrue();
  });

  it('preloads an existing autopilot pack, handles closest lookup errors and saves to an already-imported project', () => {
    const autoAi = jasmine.createSpyObj('AiService', ['applicationPack', 'autopilotPackForOffer']);
    const autoCv = jasmine.createSpyObj('CvProfileService', ['closestToOffer', 'dossier']);
    const autoOffers = jasmine.createSpyObj('OfferService', ['importOffer']);
    const autoProjects = jasmine.createSpyObj('ProjectService', ['addProjectNote']);
    const autoNotif = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    const autoClipboard = jasmine.createSpyObj('Clipboard', ['copy']);
    autoClipboard.copy.and.returnValue(true);
    autoCv.closestToOffer.and.returnValue(throwError(() => new Error('down')));
    autoAi.autopilotPackForOffer.and.returnValue(of({
      subject: null,
      message: 'Pre-drafted message',
      screening: ['Remote? — Full remote', 'Standalone note'],
      rate: null
    }));

    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      imports: [OfferPackComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
        { provide: AiService, useValue: autoAi },
        { provide: OfferService, useValue: autoOffers },
        { provide: ProjectService, useValue: autoProjects },
        { provide: ProjectAttachmentService, useValue: jasmine.createSpyObj('ProjectAttachmentService', ['upload']) },
        { provide: CvProfileService, useValue: autoCv },
        { provide: CvVersionService, useValue: jasmine.createSpyObj('CvVersionService', ['create']) },
        { provide: NotificationService, useValue: autoNotif },
        { provide: Clipboard, useValue: autoClipboard },
        { provide: UserManagementService, useValue: {} }
      ]
    });
    const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    const f = TestBed.createComponent(OfferPackComponent);
    f.componentRef.setInput('offerId', 8);
    f.componentRef.setInput('importedProjectId', 99);
    f.detectChanges();

    const comp = f.componentInstance;
    expect(comp.closest).toBeNull();
    expect(comp.pack?.message).toBe('Pre-drafted message');
    expect(comp.pack?.screening).toEqual([
      { question: 'Remote?', answer: 'Full remote' },
      { question: 'Standalone note', answer: '' }
    ]);

    // Copy without subject copies raw message only; downloadClosest is a no-op when closest is null
    comp.copy();
    expect(autoClipboard.copy).toHaveBeenCalledWith('Pre-drafted message');
    comp.downloadClosest();
    expect(autoCv.dossier).not.toHaveBeenCalled();

    // Saving when importedProjectId is set skips offers.importOffer
    autoProjects.addProjectNote.and.returnValue(of({ id: 2 } as ProjectNote));
    comp.addToPipeline();
    expect(autoOffers.importOffer).not.toHaveBeenCalled();
    expect(autoProjects.addProjectNote).toHaveBeenCalledWith(99, jasmine.any(String));
    expect(navigate).toHaveBeenCalledWith(['/projects', 99]);

    // prepare() does nothing when neither offerId nor projectId is set; ngOnInit with neither skips lookup
    comp.offerId = undefined;
    comp.projectId = undefined;
    comp.prepare();
    expect(autoAi.applicationPack).not.toHaveBeenCalled();
    comp.ngOnInit();

    // prepare() with null subject, null screening in autopilot pack, and punctuation-only CV profile name fallback
    comp.offerId = 8;
    comp.pack = null;
    autoAi.autopilotPackForOffer.and.returnValue(of({ subject: 'Hi', message: 'Body', screening: null, rate: 600 }));
    comp.ngOnInit();
    expect(comp.pack!.screening).toEqual([]);

    autoAi.applicationPack.and.returnValue(of({ subject: null, message: 'No subj', screening: [], rate: 0, rateReasons: [] }));
    comp.prepare();
    expect(comp.subject.value).toBe('');

    comp.closest = { id: 5, name: '!!!' } as CvProfile;
    autoCv.dossier.and.returnValue(of(new Blob(['%PDF'])));
    const dlLink = document.createElement('a');
    spyOn(document, 'createElement').and.returnValue(dlLink);
    spyOn(dlLink, 'click');
    comp.downloadClosest();
    expect(dlLink.download).toBe('cv-profile.pdf');
  });
});
