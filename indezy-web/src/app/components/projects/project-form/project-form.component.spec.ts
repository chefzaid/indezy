import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideNativeDateAdapter } from '@angular/material/core';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { HttpErrorResponse } from '@angular/common/http';
import { of, throwError } from 'rxjs';
import { MatDialog, MatDialogRef } from '@angular/material/dialog';
import { AiPosting, ClientDto, Offer, OfferLink, ProjectDto, ProjectStatus } from '../../../models';
import { AuthService } from '../../../services/auth/auth.service';
import { ClientService } from '../../../services/client/client.service';
import { ContactService } from '../../../services/contact/contact.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { OfferService } from '../../../services/offer/offer.service';
import { ProjectService } from '../../../services/project/project.service';
import { SeasonService } from '../../../services/season/season.service';
import { SourceService } from '../../../services/source/source.service';
import { NEW_RECORD, ProjectFormComponent } from './project-form.component';

describe('ProjectFormComponent', () => {
  const clients = [
    { id: 1, companyName: 'Société Générale', city: 'Paris', isFinal: true },
    { id: 2, companyName: 'Exemple Conseil', city: 'Lyon', isFinal: false },
    { id: 3, companyName: 'Airbus', city: 'Toulouse', isFinal: true }
  ] as ClientDto[];
  let projects: jasmine.SpyObj<ProjectService>;
  let offers: jasmine.SpyObj<OfferService>;
  let clientService: jasmine.SpyObj<ClientService>;
  let sourceService: jasmine.SpyObj<SourceService>;
  let contactService: jasmine.SpyObj<ContactService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let navigate: jasmine.Spy;

  function create(id?: number, query: Record<string, string> = {}, fragment: string | null = null): ComponentFixture<ProjectFormComponent> {
    projects = jasmine.createSpyObj('ProjectService', ['getById', 'create', 'update']);
    offers = jasmine.createSpyObj('OfferService', ['resolveLink', 'importOffer', 'importPosting']);
    clientService = jasmine.createSpyObj('ClientService', ['getByFreelanceId', 'create']);
    clientService.getByFreelanceId.and.returnValue(of(clients));
    sourceService = jasmine.createSpyObj('SourceService', ['getByFreelanceId', 'create']);
    sourceService.getByFreelanceId.and.returnValue(of([]));
    contactService = jasmine.createSpyObj('ContactService', ['create']);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error', 'errorWithAction']);
    TestBed.configureTestingModule({
      imports: [ProjectFormComponent, TranslateModule.forRoot()],
      providers: [
        provideRouter([]),
        provideNativeDateAdapter(),
        { provide: ActivatedRoute, useValue: { params: of(id ? { id } : {}), snapshot: { queryParamMap: convertToParamMap(query), fragment } } },
        { provide: ProjectService, useValue: projects },
        { provide: OfferService, useValue: offers },
        { provide: ClientService, useValue: clientService },
        { provide: SourceService, useValue: sourceService },
        { provide: ContactService, useValue: contactService },
        { provide: SeasonService, useValue: { getByFreelanceId: () => of([{ id: 4, name: 'Automne', startDate: '2026-09-01', active: true }]) } },
        { provide: AuthService, useValue: { getUser: () => ({ id: 7 }) } },
        { provide: NotificationService, useValue: notifications }
      ]
    });
    navigate = spyOn(TestBed.inject(Router), 'navigate');
    return TestBed.createComponent(ProjectFormComponent);
  }

  function clientField(fixture: ComponentFixture<ProjectFormComponent>): HTMLElement {
    return fixture.nativeElement.querySelector('mat-select[formControlName="clientId"]');
  }

  it('shows an ESN that is the client of an opportunity added from the offer feed', async () => {
    const fixture = create(40);
    projects.getById.and.returnValue(of({ id: 40, role: 'Développeur Java', dailyRate: 600, clientId: 2, freelanceId: 7 } as ProjectDto));
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(clientField(fixture).textContent?.trim()).toBe('Exemple Conseil');
    expect(fixture.componentInstance.clients.map(client => client.companyName)).toEqual(['Airbus', 'Société Générale']);
    expect(fixture.componentInstance.intermediaries.map(client => client.companyName)).toEqual(['Exemple Conseil']);
  });

  it('creates an opportunity in the running season and opens it', () => {
    const fixture = create();
    projects.create.and.returnValue(of({ id: 41 } as ProjectDto));
    fixture.detectChanges();
    const component = fixture.componentInstance;
    component.projectForm.patchValue({ role: 'Architecte cloud', dailyRate: 700, clientId: 3 });

    component.onSubmit();

    expect(projects.create).toHaveBeenCalledWith(jasmine.objectContaining({
      role: 'Architecte cloud', dailyRate: 700, clientId: 3, seasonId: 4, status: ProjectStatus.CONTACT, freelanceId: 7
    }));
    expect(navigate).toHaveBeenCalledWith(['/projects', 41], { replaceUrl: true });
  });

  it('preselects client or middleman passed in query params for a new opportunity', () => {
    const withClient = create(undefined, { clientId: '3' });
    withClient.detectChanges();
    expect(withClient.componentInstance.projectForm.value.clientId).toBe(3);

    TestBed.resetTestingModule();
    const withEsn = create(undefined, { middlemanId: '9' });
    withEsn.detectChanges();
    expect(withEsn.componentInstance.projectForm.value.middlemanId).toBe(9);
  });

  it('fills the working days of the year, its public holidays left out, and of the next one from November', () => {
    const component = create().componentInstance;
    const days = component.projectForm.get('daysPerYear')!;
    jasmine.clock().install();
    try {
      // 2026: 261 weekdays, 9 public holidays among them (15 August and 1 November fall on a weekend).
      jasmine.clock().mockDate(new Date(2026, 5, 1));
      component.setMaxWorkableDays();
      expect(days.value).toBe(252);
      // From November, the mission is likely to run over the next year: 2027's.
      jasmine.clock().mockDate(new Date(2026, 10, 2));
      component.setMaxWorkableDays();
      expect(days.value).toBe(254);
    } finally {
      jasmine.clock().uninstall();
    }
  });

  it('takes 366 days to bill in a leap year, as the server does', () => {
    const component = create().componentInstance;
    const days = component.projectForm.get('daysPerYear')!;
    days.setValue(366);
    expect(days.valid).toBeTrue();
    days.setValue(367);
    expect(days.hasError('max')).toBeTrue();
  });

  it('refuses a rate or a duration no mission has, as the server would, saying why', () => {
    const fixture = create();
    fixture.detectChanges();
    const component = fixture.componentInstance;
    component.projectForm.patchValue({ role: 'Architecte cloud', dailyRate: 700, clientId: 3, durationInMonths: 100000000,
      remoteDaysPerMonth: 40, orderRenewalInMonths: 500 });

    component.onSubmit();

    expect(projects.create).not.toHaveBeenCalled();
    expect(component.getFieldError('durationInMonths')).toBe('errors.maxValue');
    expect(component.projectForm.controls['durationInMonths'].errors?.['max'].max).toBe(120);
    expect(component.projectForm.controls['remoteDaysPerMonth'].errors?.['max'].max).toBe(31);
    expect(component.getFieldError('orderRenewalInMonths')).toBe('errors.maxValue');
    component.projectForm.patchValue({ dailyRate: 1000000, durationInMonths: 6, remoteDaysPerMonth: 10, orderRenewalInMonths: 3 });
    expect(component.projectForm.controls['dailyRate'].hasError('max')).toBeTrue();
  });

  describe('from an offer link', () => {
    const offer = { id: 7, title: 'Développeur Java', siteName: 'Free-Work' } as Offer;
    const link: OfferLink = {
      status: 'FOUND', siteName: 'Free-Work', offer,
      draft: {
        project: { role: 'Développeur Java', dailyRate: 650, techStack: 'Java, Spring', workMode: 'HYBRID', remoteDaysPerMonth: 9,
          startDate: '2026-11-02', durationInMonths: 6, link: 'https://www.free-work.com/fr/mission/7', status: ProjectStatus.CONTACT },
        clientName: 'Nouvelle ESN', sourceName: 'Free-Work'
      }
    };

    function fill(query: Record<string, string> = {}): ComponentFixture<ProjectFormComponent> {
      const fixture = create(undefined, query);
      fixture.detectChanges();
      fixture.componentInstance.fillFromOffer(link);
      fixture.detectChanges();
      return fixture;
    }

    it('offers the field on a new opportunity only, focused when opened to start from a link', () => {
      const fresh = create(undefined, { from: 'link' });
      fresh.detectChanges();
      expect(fresh.componentInstance.startFromLink).toBeTrue();
      expect(fresh.componentInstance.initialLink).toBeNull();
      expect(fresh.nativeElement.querySelector('app-offer-link-field')).not.toBeNull();

      // The browser extension hands the offer's address with the page; without "from=link" it is ignored.
      TestBed.resetTestingModule();
      const handed = create(undefined, { from: 'link', url: 'https://jobs.example/7' });
      offers.resolveLink.and.returnValue(of({ status: 'GONE', siteName: 'jobs.example' } as OfferLink));
      handed.detectChanges();
      expect(handed.componentInstance.initialLink).toBe('https://jobs.example/7');
      expect(offers.resolveLink).toHaveBeenCalledWith('https://jobs.example/7');
      TestBed.resetTestingModule();
      const plain = create(undefined, { url: 'https://jobs.example/7' });
      plain.detectChanges();
      expect(plain.componentInstance.initialLink).toBeNull();

      TestBed.resetTestingModule();
      const editing = create(40);
      projects.getById.and.returnValue(of({ id: 40, role: 'Développeur Java', dailyRate: 600, clientId: 1 } as ProjectDto));
      editing.detectChanges();
      expect(editing.nativeElement.querySelector('app-offer-link-field')).toBeNull();
    });

    it('fills the form in, keeping the stage chosen, and names the ESN to create', () => {
      const fixture = fill({ status: ProjectStatus.INTERVIEW });
      const form = fixture.componentInstance.projectForm.value;

      expect(form).toEqual(jasmine.objectContaining({
        role: 'Développeur Java', dailyRate: 650, techStack: 'Java, Spring', workMode: 'HYBRID', remoteDaysPerMonth: 9,
        durationInMonths: 6, link: 'https://www.free-work.com/fr/mission/7', clientId: NEW_RECORD, sourceId: NEW_RECORD,
        status: ProjectStatus.INTERVIEW
      }));
      expect(fixture.nativeElement.querySelector('[data-from-offer]').textContent).toContain('projects.offerLink.linked');
      expect(fixture.componentInstance.newClientName).toBe('Nouvelle ESN');
    });

    it('adds the offer to the pipeline as corrected, its new client and source made on the server', () => {
      const fixture = fill();
      offers.importOffer.and.returnValue(of({ id: 42 } as ProjectDto));
      fixture.componentInstance.projectForm.patchValue({ role: 'Tech lead Java' });

      fixture.componentInstance.onSubmit();

      expect(projects.create).not.toHaveBeenCalled();
      const [offerId, sent] = offers.importOffer.calls.mostRecent().args;
      expect(offerId).toBe(7);
      expect(sent).toEqual(jasmine.objectContaining({ role: 'Tech lead Java', clientId: undefined, sourceId: undefined, freelanceId: 7 }));
      expect(navigate).toHaveBeenCalledWith(['/projects', 42], { replaceUrl: true });
    });

    it('keeps a client and source the workspace has', () => {
      const fixture = create();
      fixture.detectChanges();
      fixture.componentInstance.fillFromOffer({ ...link, draft: { ...link.draft!, project: { ...link.draft!.project, clientId: 2, sourceId: 5 } } });
      offers.importOffer.and.returnValue(of({ id: 42 } as ProjectDto));

      fixture.componentInstance.onSubmit();

      expect(fixture.componentInstance.newClientName).toBeUndefined();
      expect(offers.importOffer.calls.mostRecent().args[1]).toEqual(jasmine.objectContaining({ clientId: 2, sourceId: 5 }));
    });

    it('says when the mission joined the pipeline meanwhile', () => {
      spyOn(console, 'error');
      const fixture = fill();
      offers.importOffer.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));

      fixture.componentInstance.onSubmit();

      expect(notifications.error).toHaveBeenCalledWith('projects.offerLink.alreadyInPipeline');
      expect(fixture.componentInstance.isSubmitting).toBeFalse();
    });

    it('adds a posting of another site as corrected, with the client and source its draft names', () => {
      const fixture = create();
      fixture.detectChanges();
      const posting: OfferLink = { status: 'POSTING', siteName: 'acme-careers.fr', draft: {
        project: { role: 'Développeur Java', dailyRate: 600, link: 'https://www.acme-careers.fr/postes/42', status: ProjectStatus.CONTACT },
        clientName: 'Acme', sourceName: 'acme-careers.fr', sourceLink: 'https://www.acme-careers.fr' } };
      fixture.componentInstance.fillFromOffer(posting);
      fixture.detectChanges();
      offers.importPosting.and.returnValue(of({ id: 44 } as ProjectDto));

      expect(fixture.nativeElement.querySelector('[data-from-offer]').textContent).toContain('projects.offerLink.linked');
      expect(fixture.componentInstance.newClientName).toBe('Acme');
      fixture.componentInstance.onSubmit();

      expect(offers.importOffer).not.toHaveBeenCalled();
      expect(projects.create).not.toHaveBeenCalled();
      const [sent] = offers.importPosting.calls.mostRecent().args;
      expect(sent).toEqual(jasmine.objectContaining({ clientName: 'Acme', sourceName: 'acme-careers.fr', sourceLink: 'https://www.acme-careers.fr' }));
      expect(sent.project).toEqual(jasmine.objectContaining({ role: 'Développeur Java', clientId: undefined, sourceId: undefined }));
      expect(navigate).toHaveBeenCalledWith(['/projects', 44], { replaceUrl: true });
      // A link that gave nothing to fill in leaves the form as it is.
      fixture.componentInstance.fillFromOffer({ status: 'GONE', siteName: 'acme-careers.fr' });
      expect(fixture.componentInstance.offerLink).toBe(posting);
    });

    it('fills the form in from a posting read by AI, preserving both end client and ESN middleman', () => {
      const fixture = create();
      fixture.detectChanges();
      const dialog = TestBed.inject(MatDialog);
      const posting = { role: 'Développeur Java Senior', company: 'Conseil X', companyIsIntermediary: true, endClient: 'Banque Y',
        dailyRate: 650, techStack: ['Java', 'Kafka'], place: '92400 Courbevoie', workMode: 'HYBRID', remoteDaysPerMonth: 8,
        startDate: '2027-01-04', durationInMonths: null, summary: 'Mission backend Java' } as AiPosting;
      spyOn(dialog, 'open').and.returnValue({ afterClosed: () => of({ posting, text: 'Mission Java Senior...' }) } as MatDialogRef<unknown>);
      fixture.componentInstance.readPosting();
      fixture.detectChanges();

      expect(fixture.componentInstance.newClientName).toBe('Banque Y');
      expect(fixture.componentInstance.newClientIsFinal).toBeTrue();
      expect(fixture.componentInstance.newMiddlemanName).toBe('Conseil X');
      expect(fixture.componentInstance.offerLink?.status).toBe('POSTING');
      expect(fixture.componentInstance.projectForm.value).toEqual(jasmine.objectContaining({ role: 'Développeur Java Senior', dailyRate: 650,
        techStack: 'Java, Kafka', workMode: 'HYBRID', remoteDaysPerMonth: 8, workAddress: '92400 Courbevoie',
        description: 'Mission backend Java\n\nMission Java Senior...', durationInMonths: '', middlemanId: NEW_RECORD }));
      offers.importPosting.and.returnValue(of({ id: 45 } as ProjectDto));
      fixture.componentInstance.onSubmit();
      expect(offers.importPosting.calls.mostRecent().args[0]).toEqual(jasmine.objectContaining({
        clientName: 'Banque Y',
        clientIsFinal: true,
        middlemanName: 'Conseil X',
        sourceName: 'ai.posting.sourceName'
      }));
    });

    it('uses raw posting text as description when AI extraction is skipped', () => {
      const fixture = create();
      fixture.detectChanges();
      const dialog = TestBed.inject(MatDialog);
      spyOn(dialog, 'open').and.returnValue({ afterClosed: () => of({ posting: null, text: 'Raw PDF posting text' }) } as MatDialogRef<unknown>);
      fixture.componentInstance.readPosting();
      expect(fixture.componentInstance.projectForm.value.description).toBe('Raw PDF posting text');
      expect(fixture.componentInstance.offerLink).toBeUndefined();
    });

    it('creates inline client, inline source, and optional recruiter contact without leaving the page', () => {
      const fixture = create();
      fixture.detectChanges();
      const comp = fixture.componentInstance;

      clientService.create.and.returnValue(of({ id: 50, companyName: 'Nouvelle Corp', city: 'Nantes', isFinal: true, freelanceId: 7 } as ClientDto));
      comp.openInlineClient('client');
      comp.inlineClientName = 'Nouvelle Corp';
      comp.inlineClientCity = 'Nantes';
      comp.saveInlineClient();
      expect(comp.projectForm.value.clientId).toBe(50);
      expect(comp.clients.some(c => c.id === 50)).toBeTrue();

      sourceService.create.and.returnValue(of({ id: 60, name: 'Cooptation LinkedIn', type: 'REFERRAL', freelanceId: 7 }));
      comp.toggleInlineSource();
      comp.inlineSourceName = 'Cooptation LinkedIn';
      comp.inlineSourceType = 'REFERRAL';
      comp.saveInlineSource();
      expect(comp.projectForm.value.sourceId).toBe(60);

      comp.keepExternalLink('https://linkedin.com/jobs/123');
      expect(comp.projectForm.value.link).toBe('https://linkedin.com/jobs/123');

      comp.projectForm.patchValue({ role: 'Architecte Data', dailyRate: 0, workMode: 'HYBRID', remoteDaysPerMonth: 10, workAddress: 'Paris' });
      comp.projectForm.patchValue({ workMode: 'REMOTE' });
      expect(comp.projectForm.value.remoteDaysPerMonth).toBe('');
      expect(comp.projectForm.value.workAddress).toBe('');

      comp.showContactSection = true;
      comp.contactForm.patchValue({ firstName: 'Léa', lastName: 'Martin', email: 'lea@nouvelle.fr' });
      projects.create.and.returnValue(of({ id: 99, clientId: 50 } as ProjectDto));
      contactService.create.and.returnValue(of({ id: 88, firstName: 'Léa', clientId: 50 }));
      comp.onSubmit();

      expect(projects.create).toHaveBeenCalled();
      expect(contactService.create).toHaveBeenCalledWith(jasmine.objectContaining({ firstName: 'Léa', lastName: 'Martin', email: 'lea@nouvelle.fr', clientId: 50 }));
      expect(navigate).toHaveBeenCalledWith(['/projects', 99], { replaceUrl: true });
    });

    it('keeps what was filled in as an opportunity of its own once unlinked', () => {
      const fixture = fill();
      fixture.componentInstance.unlinkOffer();
      fixture.detectChanges();
      fixture.componentInstance.projectForm.patchValue({ clientId: 3 });
      projects.create.and.returnValue(of({ id: 43 } as ProjectDto));

      fixture.componentInstance.onSubmit();

      expect(fixture.nativeElement.querySelector('[data-from-offer]')).toBeNull();
      expect(offers.importOffer).not.toHaveBeenCalled();
      expect(projects.create).toHaveBeenCalledWith(jasmine.objectContaining({ role: 'Développeur Java', clientId: 3 }));
    });

    it('clears the client and source to create when unlinked, and ignores a link without a draft', () => {
      const fixture = fill();

      fixture.componentInstance.unlinkOffer();

      expect(fixture.componentInstance.projectForm.value.clientId).toBeNull();
      expect(fixture.componentInstance.projectForm.value.sourceId).toBeNull();
      fixture.componentInstance.fillFromOffer({ status: 'FOUND' });
      expect(fixture.componentInstance.offerLink).toBeUndefined();
    });

    it('handles forfait pricing, workMode ONSITE, middleman clearing, captured fragment posting, and rate suggestion', () => {
      const fixture = create(undefined, { from: 'link', url: 'https://ext.example/job/9' }, 'posting=Long+captured+posting+text+from+extension');
      offers.resolveLink.and.returnValue(of({ status: 'GONE', siteName: 'ext.example' } as OfferLink));
      fixture.detectChanges();
      const comp = fixture.componentInstance;

      expect(comp.projectForm.value.description).toContain('Long captured posting text');
      expect(comp.projectForm.value.link).toBe('https://ext.example/job/9');

      // Pricing kind switch to FORFAIT and back to REGIE
      comp.projectForm.patchValue({ pricingKind: 'FORFAIT', fixedBudget: 25000, dailyRate: '' });
      expect(comp.isForfait).toBeTrue();
      expect(comp.projectForm.get('fixedBudget')?.valid).toBeTrue();
      comp.projectForm.patchValue({ pricingKind: 'REGIE' });
      expect(comp.isForfait).toBeFalse();
      expect(comp.projectForm.value.fixedBudget).toBeNull();

      // ONSITE clears remote/onsite days; clearing middleman clears nonSolicitationMonths
      comp.projectForm.patchValue({ remoteDaysPerMonth: 10, onsiteDaysPerMonth: 10, middlemanId: 2, nonSolicitationMonths: 12 });
      comp.projectForm.patchValue({ workMode: 'ONSITE', middlemanId: null });
      expect(comp.projectForm.value.remoteDaysPerMonth).toBe('');
      expect(comp.projectForm.value.onsiteDaysPerMonth).toBe('');
      expect(comp.projectForm.value.nonSolicitationMonths).toBe('');

      // Suggested rate
      comp.useSuggestedRate(720);
      expect(comp.projectForm.value.dailyRate).toBe(720);

      // AI posting matching existing workspace client + intermediary-only fallback + unknown company fallback
      const dialog = TestBed.inject(MatDialog);
      const existingPosting = {
        role: 'Lead Dev', company: 'Exemple Conseil', companyIsIntermediary: true, endClient: 'Airbus',
        dailyRate: 700, techStack: ['Java'], place: 'Toulouse', workMode: 'HYBRID', remoteDaysPerMonth: 8,
        startDate: null, durationInMonths: 6, summary: null
      } as AiPosting;
      spyOn(dialog, 'open').and.returnValue({ afterClosed: () => of({ posting: existingPosting, text: 'Raw text' }) } as MatDialogRef<unknown>);
      comp.readPosting('Custom prefill');
      expect(comp.projectForm.value.clientId).toBe(3);
      expect(comp.projectForm.value.middlemanId).toBe(2);

      // Cancel in create mode
      comp.onCancel();
      expect(navigate).toHaveBeenCalled();
    });

    it('handles load errors, edit conflict reload, inline client/source errors, and contact creation error', () => {
      spyOn(console, 'error');
      // 401 on loadProject stops loading without navigating
      const f401 = create(40);
      projects.getById.and.returnValue(throwError(() => new HttpErrorResponse({ status: 401 })));
      f401.detectChanges();
      expect(f401.componentInstance.isLoading).toBeFalse();
      expect(navigate).not.toHaveBeenCalled();

      // 404 on loadProject shows projectNotFound and navigates back
      TestBed.resetTestingModule();
      const f404 = create(40);
      projects.getById.and.returnValue(throwError(() => new HttpErrorResponse({ status: 404 })));
      f404.detectChanges();
      expect(notifications.error).toHaveBeenCalledWith('errors.projectNotFound');
      expect(navigate).toHaveBeenCalledWith(['/projects']);

      // Edit mode: 409 conflict reload action, 500 error, and cancel
      TestBed.resetTestingModule();
      const fEdit = create(40);
      projects.getById.and.returnValue(of({ id: 40, role: 'Java', dailyRate: 600, clientId: 1, freelanceId: 7 } as ProjectDto));
      fEdit.detectChanges();
      const editComp = fEdit.componentInstance;
      notifications.errorWithAction.and.returnValue(of(undefined));
      projects.update.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
      editComp.onSubmit();
      expect(notifications.errorWithAction).toHaveBeenCalledWith('errors.projectChangedMeanwhile', 'common.reload', 8000);
      expect(projects.getById).toHaveBeenCalledTimes(2);

      projects.update.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
      editComp.onSubmit();
      expect(notifications.error).toHaveBeenCalledWith('errors.updatingProject');

      editComp.onCancel();
      expect(navigate).toHaveBeenCalledWith(['/projects', 40], { replaceUrl: true });

      // Inline middleman create + toggle cancel + error + inline source error + contact create failure
      TestBed.resetTestingModule();
      const fNew = create();
      fNew.detectChanges();
      const comp = fNew.componentInstance;
      comp.openInlineClient('middleman');
      comp.openInlineClient('middleman'); // toggle off
      expect(comp.addingClientTarget).toBeNull();
      comp.openInlineClient('middleman');
      comp.inlineClientName = '   ';
      comp.saveInlineClient(); // blank guard
      expect(clientService.create).not.toHaveBeenCalled();
      comp.inlineClientName = 'ESN New';
      clientService.create.and.returnValue(throwError(() => new Error('fail')));
      comp.saveInlineClient();
      expect(notifications.error).toHaveBeenCalledWith('errors.creatingClient');
      clientService.create.and.returnValue(of({ id: 77, companyName: 'ESN New', isFinal: false, freelanceId: 7 } as ClientDto));
      comp.saveInlineClient();
      expect(comp.projectForm.value.middlemanId).toBe(77);

      comp.toggleInlineSource();
      comp.inlineSourceName = '   ';
      comp.saveInlineSource();
      expect(sourceService.create).not.toHaveBeenCalled();
      comp.inlineSourceName = 'Board X';
      sourceService.create.and.returnValue(throwError(() => new Error('fail')));
      comp.saveInlineSource();
      expect(notifications.error).toHaveBeenCalledWith('errors.creatingSource');
      comp.toggleInlineSource(); // closes & resets
      expect(comp.addingSource).toBeFalse();

      // Contact creation failure still succeeds in saving project
      comp.projectForm.patchValue({ role: 'Dev', dailyRate: 600, clientId: 1 });
      comp.showContactSection = true;
      comp.contactForm.patchValue({ firstName: 'Bob' });
      projects.create.and.returnValue(of({ id: 101, clientId: 1 } as ProjectDto));
      contactService.create.and.returnValue(throwError(() => new Error('contact fail')));
      comp.onSubmit();
      expect(notifications.error).toHaveBeenCalledWith('projects.form.contactCreateError');
      expect(notifications.success).toHaveBeenCalledWith('projects.createSuccess');
    });

    it('covers null project load, 500 project load, FORFAIT submit, LOST status lostReason, and AI posting edge cases', () => {
      spyOn(console, 'error');
      // Null project returned from getById navigates back with projectNotFound
      const fNull = create(41);
      projects.getById.and.returnValue(of(null as unknown as ProjectDto));
      fNull.detectChanges();
      expect(notifications.error).toHaveBeenCalledWith('errors.projectNotFound');

      // 500 error on getById shows loadingProject
      TestBed.resetTestingModule();
      const f500 = create(42);
      projects.getById.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
      f500.detectChanges();
      expect(notifications.error).toHaveBeenCalledWith('errors.loadingProject');

      // FORFAIT + LOST status + AI posting edge cases (unknown company, companyIsIntermediary without endClient, non-intermediary)
      TestBed.resetTestingModule();
      const fForfait = create();
      fForfait.detectChanges();
      const comp = fForfait.componentInstance;
      comp.projectForm.patchValue({
        role: 'Audit', pricingKind: 'FORFAIT', fixedBudget: 15000, dailyRate: '', status: ProjectStatus.LOST,
        lostReason: 'RATE_TOO_HIGH', clientId: 1
      });
      projects.create.and.returnValue(of({ id: 105 } as ProjectDto));
      comp.onSubmit();
      expect(projects.create).toHaveBeenCalledWith(jasmine.objectContaining({
        pricingKind: 'FORFAIT', fixedBudget: 15000, dailyRate: 0, lostReason: 'RATE_TOO_HIGH'
      }));

      // AI posting: companyIsIntermediary without endClient -> clientIsFinal=false; blank company -> unknownCompany
      const dialog = TestBed.inject(MatDialog);
      spyOn(dialog, 'open').and.returnValue({
        afterClosed: () => of({
          posting: {
            role: null, company: '   ', companyIsIntermediary: false, endClient: null,
            dailyRate: null, techStack: [], place: null, workMode: null, remoteDaysPerMonth: null,
            startDate: null, durationInMonths: null, summary: 'Raw summary'
          } as unknown as AiPosting,
          text: 'Raw summary already here'
        })
      } as MatDialogRef<unknown>);
      comp.readPosting();
      expect(comp.newClientName).toBe('ai.posting.unknownCompany');
      expect(comp.projectForm.value.description).toBe('Raw summary already here');
    });

    it('covers query posting fallback, link preservation, longer capturedPosting, reference load failure, unsaved guard, and saved-without-id', () => {
      spyOn(console, 'error');
      const fixture = create(undefined, { from: 'link', url: 'https://board.example/1', posting: 'L'.repeat(200) });
      offers.resolveLink.and.returnValue(of({ status: 'GONE', siteName: 'board.example' } as OfferLink));
      clientService.getByFreelanceId.and.returnValue(throwError(() => new Error('down')));
      fixture.detectChanges();
      const comp = fixture.componentInstance;

      expect(notifications.error).toHaveBeenCalledWith('errors.loadingClients');
      expect(comp.capturedPosting).toBe('L'.repeat(200));

      // keepExternalLink does not overwrite existing link
      comp.keepExternalLink('https://other.example/2');
      expect(comp.projectForm.value.link).toBe('https://board.example/1');

      // fillFromOffer preserves longer capturedPosting when scraped description is short (<120 chars)
      comp.fillFromOffer({
        status: 'POSTING', siteName: 'board.example',
        draft: {
          project: { role: 'Dev', dailyRate: 600, description: 'Short snippet', status: ProjectStatus.CONTACT, clientId: 1, middlemanId: 2, sourceId: 5 },
          clientName: 'X', sourceName: 'Y'
        }
      });
      expect(comp.projectForm.value.description).toBe('L'.repeat(200));

      // unlinkOffer preserves real (non-NEW_RECORD) clientId, middlemanId, sourceId
      comp.unlinkOffer();
      expect(comp.projectForm.value.clientId).toBe(1);
      expect(comp.projectForm.value.middlemanId).toBe(2);
      expect(comp.projectForm.value.sourceId).toBe(5);

      // hasUnsavedChanges & warnBeforeUnload
      expect(comp.hasUnsavedChanges()).toBeTrue();
      const unloadEvent = new Event('beforeunload', { cancelable: true }) as BeforeUnloadEvent;
      comp.warnBeforeUnload(unloadEvent);
      expect(unloadEvent.defaultPrevented).toBeTrue();

      // onSubmit returning project without id navigates to /projects list
      projects.create.and.returnValue(of({} as ProjectDto));
      comp.onSubmit();
      expect(navigate).toHaveBeenCalledWith(['/projects'], { replaceUrl: true });
      expect(comp.hasUnsavedChanges()).toBeFalse();
    });

    it('covers contactForm dirty guard, posting without url, loadProject guard, null pricing/lostReason submit, and intermediary-only posting', () => {
      const fixture = create(undefined, { from: 'link', posting: 'Standalone posting body' });
      fixture.detectChanges();
      const comp = fixture.componentInstance;

      // contactForm.dirty triggers hasUnsavedChanges only when the inline contact section is open
      comp.projectForm.markAsPristine();
      comp.contactForm.markAsDirty();
      expect(comp.hasUnsavedChanges()).toBeFalse();
      comp.showContactSection = true;
      expect(comp.hasUnsavedChanges()).toBeTrue();
      comp.showContactSection = false;
      comp.contactForm.markAsPristine();

      // loadProject() returns early when projectId is unset
      comp['loadProject']();
      expect(projects.getById).not.toHaveBeenCalled();

      // fillFromOffer with null description and null link in projectForm
      comp.projectForm.patchValue({ description: null, link: null });
      comp.fillFromOffer({
        status: 'POSTING', siteName: 'Site',
        draft: { project: { role: 'Dev', dailyRate: 600, status: ProjectStatus.CONTACT, description: undefined }, clientName: 'C', sourceName: 'S' }
      });

      // onSubmit with null pricingKind & LOST status with null lostReason
      comp.unlinkOffer();
      comp.projectForm.patchValue({
        role: 'Backend', pricingKind: null, dailyRate: 650, status: ProjectStatus.LOST, lostReason: null, clientId: 1
      });
      projects.create.and.returnValue(of({ id: 201 } as ProjectDto));
      comp.onSubmit();
      expect(projects.create).toHaveBeenCalledWith(jasmine.objectContaining({ pricingKind: 'REGIE', lostReason: undefined }));

      // fillFromPosting with companyIsIntermediary=true and endClient=null -> clientIsFinal=false, matched against intermediaries
      comp.intermediaries = [{ id: 88, companyName: 'ESN Match' } as ClientDto];
      comp['fillFromPosting']({
        posting: {
          role: 'Lead', company: 'ESN Match', companyIsIntermediary: true, endClient: null,
          dailyRate: 700, techStack: ['Java'], place: 'Paris', workMode: 'HYBRID',
          remoteDaysPerMonth: 8, startDate: null, durationInMonths: 6, summary: null
        } as unknown as AiPosting,
        text: 'Mission text'
      });
      expect(comp.projectForm.value.clientId).toBe(88);

      // fillFromPosting with company=null & endClient='Direct Final' -> clientIsFinal=undefined
      comp['fillFromPosting']({
        posting: {
          role: 'Lead', company: null, companyIsIntermediary: false, endClient: 'Direct Final',
          dailyRate: 700, techStack: ['Java'], place: 'Paris', workMode: 'HYBRID',
          remoteDaysPerMonth: 8, startDate: null, durationInMonths: 6, summary: null
        } as unknown as AiPosting,
        text: 'Mission text'
      });
      expect(comp.newClientName).toBe('Direct Final');

      // fillFromPosting with both intermediary company & distinct endClient -> sets middlemanName when unmatched
      comp['fillFromPosting']({
        posting: {
          role: 'Architect', company: 'Unmatched ESN', companyIsIntermediary: true, endClient: 'Grand Compte',
          dailyRate: 750, techStack: ['Java'], place: 'Paris', workMode: 'HYBRID',
          remoteDaysPerMonth: 8, startDate: null, durationInMonths: 6, summary: null
        } as unknown as AiPosting,
        text: 'Mission text'
      });
      expect(comp.newClientName).toBe('Grand Compte');
      expect(comp.newMiddlemanName).toBe('Unmatched ESN');
      comp.unlinkOffer();
      expect(comp.projectForm.value.middlemanId).toBeNull();

      // fillFromPosting with direct company (companyIsIntermediary=false) and with matched intermediary ESN
      comp['fillFromPosting']({
        posting: {
          role: 'Staff', company: 'Direct Corp', companyIsIntermediary: false, endClient: null,
          dailyRate: 700, techStack: ['Java'], place: 'Paris', workMode: 'HYBRID',
          remoteDaysPerMonth: 8, startDate: null, durationInMonths: 6, summary: null
        } as unknown as AiPosting,
        text: 'Direct mission'
      });
      expect(comp.newClientName).toBe('Direct Corp');
      comp['fillFromPosting']({
        posting: {
          role: 'Architect', company: 'ESN Match', companyIsIntermediary: true, endClient: 'Grand Compte',
          dailyRate: 750, techStack: ['Java'], place: 'Paris', workMode: 'HYBRID',
          remoteDaysPerMonth: 8, startDate: null, durationInMonths: 6, summary: null
        } as unknown as AiPosting,
        text: 'Matched ESN mission'
      });
      expect(comp.projectForm.value.middlemanId).toBe(88);
    });
  });
});
