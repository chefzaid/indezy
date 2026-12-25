import { Component, OnInit, OnDestroy, ChangeDetectionStrategy, inject, HostListener } from '@angular/core';
import { Location } from '@angular/common';

import { RouterModule, Router, ActivatedRoute } from '@angular/router';
import { FormsModule, ReactiveFormsModule, FormBuilder, FormGroup, Validators } from '@angular/forms';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatSelectModule } from '@angular/material/select';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { MatDatepickerModule } from '@angular/material/datepicker';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatTooltipModule } from '@angular/material/tooltip';
import { Subject, catchError, forkJoin, of, switchMap, takeUntil } from 'rxjs';
import { TranslateModule, TranslateService } from '@ngx-translate/core';

import { HttpErrorResponse } from '@angular/common/http';
import { ProjectService } from '../../../services/project/project.service';
import { OfferService } from '../../../services/offer/offer.service';
import { ClientService } from '../../../services/client/client.service';
import { ContactService } from '../../../services/contact/contact.service';
import { SourceService } from '../../../services/source/source.service';
import { SeasonService } from '../../../services/season/season.service';
import { Season } from '../../../models/season.models';
import { AuthService } from '../../../services/auth/auth.service';
import { ProjectDto, ClientDto, SourceDto, SourceType, User, ProjectStatus, LOST_REASONS, isRefusedStatus, PROJECT_STATUS_COLORS, OfferLink, DEFAULT_DAYS_PER_YEAR, DAILY_RATE_MAX, PostingImport } from '../../../models';
import { NotificationService } from '../../../services/notification/notification.service';
import { fromIsoDate, toIsoDate } from '../../../shared/locale/app-locale';
import { blankToNull } from '../../../shared/utils/form-payload';
import { trimmed } from '../../../shared/utils/trimmed-email';
import { fieldError } from '../../../shared/utils/form-errors';
import { OfferLinkFieldComponent } from './offer-link-field/offer-link-field.component';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { MatDialog } from '@angular/material/dialog';
import { AiRateSuggestionComponent } from './ai-rate-suggestion/ai-rate-suggestion.component';
import { AiPostingDialogComponent, AiPostingDialogData, AiPostingResult } from './ai-posting-dialog/ai-posting-dialog.component';
import { LeavesUnsaved, warnIfUnsaved } from '../../../shared/guards/unsaved-changes.guard';
import { FREE_TEXT_MAX } from '../../../shared/utils/text-limits';
import { BackNavigationService } from '../../../shared/services/back-navigation.service';

/** The value of a client or source the offer names and the workspace does not have yet: created when the form is saved. */
export const NEW_RECORD = -1;

/** A daily rate no mission reaches, as the server takes it: past it, a typing slip. */
export const RATE_MAX = DAILY_RATE_MAX;
/** Ten years, as the server takes them: a duration or a renewal past it is a typing slip. */
export const MONTHS_MAX = 120;

@Component({
    selector: 'app-project-form',
    imports: [AiRateSuggestionComponent, PageHeaderComponent,
    RouterModule,
    FormsModule,
    ReactiveFormsModule,
    MatCardModule,
    MatButtonModule,
    MatIconModule,
    MatInputModule,
    MatFormFieldModule,
    MatSelectModule,
    MatSlideToggleModule,
    MatDatepickerModule,
    MatProgressSpinnerModule,
    MatTooltipModule,
    TranslateModule,
    OfferLinkFieldComponent
],
    templateUrl: './project-form.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    styleUrls: ['./project-form.component.scss']
})
export class ProjectFormComponent implements OnInit, OnDestroy, LeavesUnsaved {
  readonly freeTextMax = FREE_TEXT_MAX;
  /** Set once saved: the page is then left without asking. */
  private saved = false;

  /** Whether what was typed would be lost by leaving: the form changed and not saved. */
  hasUnsavedChanges(): boolean {
    return !this.saved && (this.projectForm.dirty || this.contactForm.dirty);
  }

  @HostListener('window:beforeunload', ['$event'])
  warnBeforeUnload(event: BeforeUnloadEvent): void {
    warnIfUnsaved(this, event);
  }

  projectForm: FormGroup;
  /** Optional recruiter/contact created alongside a new opportunity. */
  contactForm: FormGroup;
  showContactSection = false;

  /** Inline creation state so a manual opportunity never forces leaving the page. */
  addingClientTarget: 'client' | 'middleman' | null = null;
  inlineClientName = '';
  inlineClientCity = '';
  inlineClientIsFinal = true;
  inlineClientSaving = false;

  addingSource = false;
  inlineSourceName = '';
  inlineSourceType: SourceType = 'NETWORK';
  inlineSourceLink = '';
  inlineSourceSaving = false;
  readonly sourceTypeOptions: SourceType[] = ['NETWORK', 'REFERRAL', 'SOCIAL_MEDIA', 'EMAIL', 'CALL', 'SMS', 'JOB_BOARD'];

  /** Final clients (companies the mission is delivered for). */
  clients: ClientDto[] = [];
  /** Intermediaries (ESN, agencies) between the freelance and the final client, or the client when that one is unknown. */
  intermediaries: ClientDto[] = [];
  sources: SourceDto[] = [];
  seasons: Season[] = [];
  isLoading = false;
  isSubmitting = false;
  isEditMode = false;
  projectId?: number;
  currentUser: User | null = null;
  /** The project as loaded, so fields this form does not edit (documents...) survive an update. */
  private loadedProject?: ProjectDto;
  /** The offer the form was filled in from: saving adds it to the pipeline. */
  offerLink?: OfferLink;
  /** The offer's publisher and site, when the workspace has no client or source of that name yet. */
  newClientName?: string;
  newClientIsFinal?: boolean;
  newMiddlemanName?: string;
  newSourceName?: string;
  /** The page was opened to start from an offer's link. */
  startFromLink = false;
  /** The offer's address handed with the page (`?from=link&url=`), as the browser extension does. */
  initialLink: string | null = null;
  /** Page text captured by the browser extension (`#posting=...`), kept for login-walled postings and 1-click AI extraction. */
  capturedPosting: string | null = null;
  readonly NEW_RECORD = NEW_RECORD;

  readonly statusOptions = Object.values(ProjectStatus);
  readonly statusColors = PROJECT_STATUS_COLORS;
  readonly lostReasons = LOST_REASONS;

  workModeOptions = [
    { value: 'REMOTE', labelKey: 'projects.workModes.remote' },
    { value: 'ONSITE', labelKey: 'projects.workModes.onsite' },
    { value: 'HYBRID', labelKey: 'projects.workModes.hybrid' }
  ];

  ratingOptions = [
    { value: 1, labelKey: 'projects.ratings.veryBad' },
    { value: 2, labelKey: 'projects.ratings.bad' },
    { value: 3, labelKey: 'projects.ratings.average' },
    { value: 4, labelKey: 'projects.ratings.good' },
    { value: 5, labelKey: 'projects.ratings.excellent' }
  ];

  private readonly destroy$ = new Subject<void>();
  private readonly dialog = inject(MatDialog);
  private readonly backNavigation = inject(BackNavigationService);
  private readonly location = inject(Location);
  private readonly contactService = inject(ContactService, { optional: true });

  constructor(
    private readonly fb: FormBuilder,
    private readonly projectService: ProjectService,
    private readonly clientService: ClientService,
    private readonly sourceService: SourceService,
    private readonly seasonService: SeasonService,
    private readonly authService: AuthService,
    private readonly router: Router,
    private readonly route: ActivatedRoute,
    private readonly notificationService: NotificationService,
    private readonly translate: TranslateService,
    private readonly offerService: OfferService
  ) {
    this.projectForm = this.createForm();
    this.contactForm = this.fb.group({
      firstName: ['', [Validators.maxLength(80)]],
      lastName: ['', [Validators.maxLength(80)]],
      email: ['', [Validators.email, Validators.maxLength(150)]],
      phone: ['', [Validators.maxLength(40)]],
      jobTitle: ['', [Validators.maxLength(120)]]
    });
  }

  ngOnInit(): void {
    this.currentUser = this.authService.getUser();
    this.loadReferenceData();

    this.startFromLink = this.route.snapshot.queryParamMap.get('from') === 'link';
    this.initialLink = this.startFromLink ? this.route.snapshot.queryParamMap.get('url') : null;
    const initialPosting = this.startFromLink ? this.readCapturedPosting() : null;
    if (initialPosting) {
      this.capturedPosting = initialPosting;
      this.projectForm.patchValue({
        link: this.initialLink ?? '',
        description: initialPosting
      });
    }
    this.projectForm.get('status')?.valueChanges
      .pipe(takeUntil(this.destroy$))
      .subscribe(status => this.followStatus(status));
    this.projectForm.get('pricingKind')?.valueChanges
      .pipe(takeUntil(this.destroy$))
      .subscribe(kind => this.followPricingKind(kind));
    this.projectForm.get('workMode')?.valueChanges
      .pipe(takeUntil(this.destroy$))
      .subscribe(mode => this.followWorkMode(mode));
    this.projectForm.get('middlemanId')?.valueChanges
      .pipe(takeUntil(this.destroy$))
      .subscribe(middlemanId => {
        if (!middlemanId) {
          this.projectForm.get('nonSolicitationMonths')?.setValue('', { emitEvent: false });
        }
      });

    const requestedStatus = this.route.snapshot.queryParamMap.get('status');
    if (requestedStatus && this.statusOptions.includes(requestedStatus as ProjectStatus)) {
      this.projectForm.patchValue({ status: requestedStatus });
    }

    const queryClientId = this.route.snapshot.queryParamMap.get('clientId');
    const queryMiddlemanId = this.route.snapshot.queryParamMap.get('middlemanId');

    this.route.params.pipe(takeUntil(this.destroy$)).subscribe(params => {
      if (params['id']) {
        this.projectId = +params['id'];
        this.isEditMode = true;
        this.loadProject();
      }
    });

    if (!this.isEditMode) {
      if (queryClientId && Number.isInteger(+queryClientId) && +queryClientId > 0) {
        this.projectForm.patchValue({ clientId: +queryClientId });
      }
      if (queryMiddlemanId && Number.isInteger(+queryMiddlemanId) && +queryMiddlemanId > 0) {
        this.projectForm.patchValue({ middlemanId: +queryMiddlemanId });
      }
    }
  }

  /** Why it was refused is kept only while the opportunity is refused: abandoned or withdrawn. */
  private followStatus(status: ProjectStatus): void {
    if (!isRefusedStatus(status)) {
      this.projectForm.get('lostReason')?.setValue(null, { emitEvent: false });
    }
  }

  /** Clears hidden location/remote fields when switching work mode so stale values are not submitted. */
  private followWorkMode(mode: string | null): void {
    if (mode === 'REMOTE') {
      this.projectForm.patchValue({ remoteDaysPerMonth: '', onsiteDaysPerMonth: '', workAddress: '' }, { emitEvent: false });
    } else if (mode === 'ONSITE') {
      this.projectForm.patchValue({ remoteDaysPerMonth: '', onsiteDaysPerMonth: '' }, { emitEvent: false });
    }
  }

  /** Switches validation between daily-rate (REGIE) and fixed-price (FORFAIT) missions. */
  private followPricingKind(kind: 'REGIE' | 'FORFAIT' | null): void {
    const dailyRate = this.projectForm.get('dailyRate');
    const fixedBudget = this.projectForm.get('fixedBudget');
    if (kind === 'FORFAIT') {
      dailyRate?.setValidators([Validators.min(0), Validators.max(RATE_MAX), Validators.pattern('^[0-9]+$')]);
      fixedBudget?.setValidators([Validators.required, Validators.min(1), Validators.max(10_000_000), Validators.pattern('^[0-9]+$')]);
    } else {
      dailyRate?.setValidators([Validators.required, Validators.min(0), Validators.max(RATE_MAX), Validators.pattern('^[0-9]+$')]);
      fixedBudget?.setValidators([Validators.min(1), Validators.max(10_000_000), Validators.pattern('^[0-9]+$')]);
      fixedBudget?.setValue(null, { emitEvent: false });
    }
    dailyRate?.updateValueAndValidity({ emitEvent: false });
    fixedBudget?.updateValueAndValidity({ emitEvent: false });
  }

  get isForfait(): boolean {
    return this.projectForm.get('pricingKind')?.value === 'FORFAIT';
  }

  readonly refused = isRefusedStatus;

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  private createForm(): FormGroup {
    return this.fb.group({
      role: ['', [trimmed(Validators.required), trimmed(Validators.minLength(2)), Validators.maxLength(255)]],
      description: [''],
      techStack: [''],
      pricingKind: ['REGIE'],
      fixedBudget: ['', [Validators.min(1), Validators.max(10_000_000), Validators.pattern('^[0-9]+$')]],
      dailyRate: ['', [Validators.required, Validators.min(0), Validators.max(RATE_MAX), Validators.pattern('^[0-9]+$')]],
      clientDailyRate: ['', [Validators.min(1), Validators.max(RATE_MAX)]],
      askedDailyRate: ['', [Validators.min(1), Validators.max(RATE_MAX)]],
      offeredDailyRate: ['', [Validators.min(1), Validators.max(RATE_MAX)]],
      workMode: [''],
      remoteDaysPerMonth: ['', [Validators.min(0), Validators.max(31)]],
      onsiteDaysPerMonth: ['', [Validators.min(0), Validators.max(31)]],
      advantages: [''],
      startDate: [''],
      durationInMonths: ['', [Validators.min(1), Validators.max(MONTHS_MAX)]],
      orderRenewalInMonths: ['', [Validators.min(0), Validators.max(MONTHS_MAX)]],
      nonSolicitationMonths: ['', [Validators.min(1), Validators.max(36), Validators.pattern('^[0-9]+$')]],
      workAddress: ['', [Validators.maxLength(255)]],
      daysPerYear: [DEFAULT_DAYS_PER_YEAR, [Validators.min(1), Validators.max(366)]],
      link: ['', Validators.maxLength(1000)],
      personalRating: [''],
      notes: [''],
      isFavorite: [false],
      status: [ProjectStatus.CONTACT, Validators.required],
      lostReason: [null],
      clientId: [null, Validators.required],
      middlemanId: [null],
      sourceId: [null],
      seasonId: [null]
    });
  }

  private loadReferenceData(): void {
    const freelanceId = this.currentUser?.id;
    if (!freelanceId) { return; }

    forkJoin({
      clients: this.clientService.getByFreelanceId(freelanceId),
      sources: this.sourceService.getByFreelanceId(freelanceId),
      seasons: this.seasonService.getByFreelanceId(freelanceId)
    })
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: ({ clients, sources, seasons }) => {
          const byName = (a: ClientDto, b: ClientDto): number => a.companyName.localeCompare(b.companyName);
          this.clients = clients.filter(client => client.isFinal !== false).sort(byName);
          this.intermediaries = clients.filter(client => client.isFinal === false).sort(byName);
          this.sources = [...sources].sort((a, b) => a.name.localeCompare(b.name));
          this.seasons = seasons;
          // A new opportunity joins the running season unless another one (or "No season") was picked.
          const seasonControl = this.projectForm.get('seasonId');
          if (!this.isEditMode && !seasonControl?.dirty && !seasonControl?.value) {
            seasonControl?.setValue(seasons.find(season => season.active)?.id ?? null);
          }
        },
        error: (error) => {
          console.error('Error loading clients and sources:', error);
          this.notificationService.error('errors.loadingClients');
        }
      });
  }

  private loadProject(): void {
    if (!this.projectId) { return; }
    
    this.isLoading = true;
    this.projectService.getById(this.projectId)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: (project) => {
          if (project) {
            this.loadedProject = project;
            this.projectForm.patchValue({
              role: project.role,
              description: project.description,
              techStack: project.techStack,
              pricingKind: project.pricingKind ?? 'REGIE',
              fixedBudget: project.fixedBudget ?? '',
              dailyRate: project.dailyRate,
              clientDailyRate: project.clientDailyRate,
              askedDailyRate: project.askedDailyRate,
              offeredDailyRate: project.offeredDailyRate,
              workMode: project.workMode,
              remoteDaysPerMonth: project.remoteDaysPerMonth,
              onsiteDaysPerMonth: project.onsiteDaysPerMonth,
              advantages: project.advantages,
              startDate: fromIsoDate(project.startDate),
              durationInMonths: project.durationInMonths,
              orderRenewalInMonths: project.orderRenewalInMonths,
              nonSolicitationMonths: project.nonSolicitationMonths ?? '',
              workAddress: project.workAddress ?? '',
              daysPerYear: project.daysPerYear,
              link: project.link,
              personalRating: project.personalRating,
              notes: project.notes,
              isFavorite: project.isFavorite ?? false,
              status: project.status ?? ProjectStatus.CONTACT,
              lostReason: project.lostReason ?? null,
              clientId: project.clientId ?? null,
              middlemanId: project.middlemanId ?? null,
              sourceId: project.sourceId ?? null,
              seasonId: project.seasonId ?? null
            });
            this.followPricingKind(project.pricingKind ?? 'REGIE');
          } else {
            this.notificationService.error('errors.projectNotFound');
            void this.router.navigate(['/projects']);
          }
          this.isLoading = false;
        },
        error: (error) => {
          // The session ended: the login page opens, back to this page once signed in again.
          if (error?.status === 401) {
            this.isLoading = false;
            return;
          }
          console.error('Error loading project:', error);
          this.notificationService.error(error?.status === 404 ? 'errors.projectNotFound' : 'errors.loadingProject');
          this.isLoading = false;
          // Nothing to show or edit: go back to the list instead of an empty page.
          void this.router.navigate(['/projects']);
        }
      });
  }

  onSubmit(): void {
    if (this.projectForm.valid && !this.isSubmitting) {
      this.isSubmitting = true;
      const formValue = blankToNull(this.projectForm.value);

      // PUT replaces the whole project: start from the loaded project so the fields this
      // form does not edit (documents, board position...) are sent back unchanged.
      const projectData: ProjectDto = {
        ...(this.loadedProject ?? {}),
        ...formValue,
        pricingKind: formValue.pricingKind ?? 'REGIE',
        dailyRate: formValue.pricingKind === 'FORFAIT' ? (formValue.dailyRate ?? 0) : formValue.dailyRate,
        fixedBudget: formValue.pricingKind === 'FORFAIT' ? formValue.fixedBudget : null,
        // Who refused is the status: abandoned by the recruiter, withdrawn by the freelance.
        refusedBy: undefined,
        lostReason: isRefusedStatus(formValue.status) ? formValue.lostReason ?? undefined : undefined,
        freelanceId: this.loadedProject?.freelanceId ?? this.currentUser?.id,
        startDate: toIsoDate(formValue.startDate),
        noSeason: !this.isEditMode && (formValue.seasonId === null || formValue.seasonId === undefined) ? true : undefined
      };

      const linked = this.isEditMode ? undefined : this.offerLink;
      const fromOffer = linked?.offer;
      // A posting of a site the feed does not collect: saved with the client and source its draft names.
      const fromPosting = linked?.status === 'POSTING' ? linked.draft : undefined;
      if (fromOffer || fromPosting) {
        // Unset, the server takes the offer's publisher and site, created when missing.
        projectData.clientId = projectData.clientId === NEW_RECORD ? undefined : projectData.clientId;
        projectData.middlemanId = projectData.middlemanId === NEW_RECORD ? undefined : projectData.middlemanId;
        projectData.sourceId = projectData.sourceId === NEW_RECORD ? undefined : projectData.sourceId;
      }
      const postingPayload: PostingImport | undefined = fromPosting ? {
        project: projectData,
        clientName: fromPosting.clientName,
        ...(this.newClientIsFinal !== undefined ? { clientIsFinal: this.newClientIsFinal } : {}),
        ...(this.newMiddlemanName && !projectData.middlemanId ? { middlemanName: this.newMiddlemanName } : {}),
        sourceName: fromPosting.sourceName,
        sourceLink: fromPosting.sourceLink
      } : undefined;
      const operation = this.isEditMode
        ? this.projectService.update(this.projectId!, projectData)
        : fromOffer ? this.offerService.importOffer(fromOffer.id, projectData)
          : postingPayload ? this.offerService.importPosting(postingPayload)
            : this.projectService.create(projectData);

      operation.pipe(
        switchMap((saved) => {
          const contactFirstName = (this.contactForm.get('firstName')?.value as string | null | undefined)?.trim();
          const targetClientId = saved?.middlemanId ?? saved?.clientId ?? projectData.middlemanId ?? projectData.clientId;
          if (!this.isEditMode && this.contactService && contactFirstName && this.contactForm.valid && targetClientId && targetClientId > 0) {
            const c = blankToNull(this.contactForm.value);
            return this.contactService.create({
              firstName: contactFirstName,
              lastName: c.lastName ?? undefined,
              email: c.email ?? undefined,
              phone: c.phone ?? undefined,
              jobTitle: c.jobTitle ?? undefined,
              clientId: targetClientId
            }).pipe(
              catchError((err) => {
                console.error('Error creating recruiter contact:', err);
                this.notificationService.error('projects.form.contactCreateError');
                return of(null);
              }),
              switchMap(() => of(saved))
            );
          }
          return of(saved);
        }),
        takeUntil(this.destroy$)
      ).subscribe({
        next: (saved) => {
          this.notificationService.success(this.isEditMode ? 'projects.updateSuccess' : 'projects.createSuccess');
          const savedId = saved?.id ?? this.projectId;
          this.saved = true;
          if (savedId) {
            this.backNavigation.leaveForm(['/projects', savedId], `/projects/${savedId}`);
          } else {
            this.backNavigation.leaveForm(['/projects'], '/projects');
          }
        },
        error: (error: HttpErrorResponse) => {
          console.error('Error saving project:', error);
          const inPipeline = (fromOffer || fromPosting) && error?.status === 409;
          // Changed meanwhile (in another tab, on another device): reloaded, the change is made on what is saved now.
          const changedMeanwhile = this.isEditMode && error?.status === 409;
          if (changedMeanwhile) {
            this.notificationService.errorWithAction('errors.projectChangedMeanwhile', 'common.reload', 8000)
              .pipe(takeUntil(this.destroy$))
              .subscribe(() => {
                this.projectForm.markAsPristine();
                this.loadProject();
              });
          } else {
            this.notificationService.error(inPipeline ? 'projects.offerLink.alreadyInPipeline'
              : this.isEditMode ? 'errors.updatingProject' : 'errors.creatingProject');
          }
          this.isSubmitting = false;
        }
      });
    } else {
      this.projectForm.markAllAsTouched();
    }
  }

  /** Preserves an external URL in the project link field when lookup could not scrape it automatically. */
  keepExternalLink(url: string): void {
    const existing = (this.projectForm.get('link')?.value as string | null | undefined)?.trim();
    if (!existing && url) {
      this.projectForm.patchValue({ link: url });
      this.projectForm.markAsDirty();
    }
  }

  openInlineClient(target: 'client' | 'middleman'): void {
    if (this.addingClientTarget === target) {
      this.cancelInlineClient();
      return;
    }
    this.addingClientTarget = target;
    this.inlineClientName = '';
    this.inlineClientCity = '';
    this.inlineClientIsFinal = target === 'client';
  }

  cancelInlineClient(): void {
    this.addingClientTarget = null;
    this.inlineClientName = '';
    this.inlineClientCity = '';
    this.inlineClientSaving = false;
  }

  saveInlineClient(): void {
    const companyName = this.inlineClientName.trim();
    const freelanceId = this.currentUser?.id;
    if (!companyName || !freelanceId || this.inlineClientSaving) {
      return;
    }
    const target = this.addingClientTarget;
    const isFinal = target === 'middleman' ? false : this.inlineClientIsFinal;
    this.inlineClientSaving = true;
    this.clientService.create({
      companyName,
      city: this.inlineClientCity.trim() || undefined,
      isFinal,
      freelanceId
    } as ClientDto).pipe(takeUntil(this.destroy$)).subscribe({
      next: (created) => {
        const byName = (a: ClientDto, b: ClientDto): number => a.companyName.localeCompare(b.companyName);
        if (created.isFinal === false) {
          this.intermediaries = [...this.intermediaries, created].sort(byName);
        } else {
          this.clients = [...this.clients, created].sort(byName);
        }
        if (target === 'middleman') {
          this.newMiddlemanName = undefined;
          this.projectForm.patchValue({ middlemanId: created.id });
        } else {
          this.newClientName = undefined;
          this.newClientIsFinal = undefined;
          this.projectForm.patchValue({ clientId: created.id });
        }
        this.projectForm.markAsDirty();
        this.notificationService.success('projects.form.inlineClientCreated');
        this.cancelInlineClient();
      },
      error: () => {
        this.notificationService.error('errors.creatingClient');
        this.inlineClientSaving = false;
      }
    });
  }

  toggleInlineSource(): void {
    this.addingSource = !this.addingSource;
    if (!this.addingSource) {
      this.inlineSourceName = '';
      this.inlineSourceType = 'NETWORK';
      this.inlineSourceLink = '';
      this.inlineSourceSaving = false;
    }
  }

  saveInlineSource(): void {
    const name = this.inlineSourceName.trim();
    const freelanceId = this.currentUser?.id;
    if (!name || !freelanceId || this.inlineSourceSaving) {
      return;
    }
    this.inlineSourceSaving = true;
    this.sourceService.create({
      name,
      type: this.inlineSourceType,
      link: this.inlineSourceLink.trim() || undefined,
      freelanceId
    } as SourceDto).pipe(takeUntil(this.destroy$)).subscribe({
      next: (created) => {
        this.sources = [...this.sources, created].sort((a, b) => a.name.localeCompare(b.name));
        this.newSourceName = undefined;
        this.projectForm.patchValue({ sourceId: created.id });
        this.projectForm.markAsDirty();
        this.notificationService.success('projects.form.inlineSourceCreated');
        this.toggleInlineSource();
      },
      error: () => {
        this.notificationService.error('errors.creatingSource');
        this.inlineSourceSaving = false;
      }
    });
  }

  /** Fills the form in from an offer found by its link, or a posting read from another site; the stage chosen stays. */
  fillFromOffer(link: OfferLink): void {
    const draft = link.draft;
    if (!draft || (!link.offer && link.status !== 'POSTING')) {
      return;
    }
    const project = draft.project;
    const existingDescription = (this.projectForm.get('description')?.value as string | null | undefined)?.trim() ?? '';
    const scrapedDescription = project.description?.trim() ?? '';
    const preservedDescription = scrapedDescription &&
      (scrapedDescription.length >= 120 || !this.capturedPosting || this.capturedPosting.length <= scrapedDescription.length)
      ? scrapedDescription
      : (this.capturedPosting || scrapedDescription || existingDescription);
    const existingLink = (this.projectForm.get('link')?.value as string | null | undefined)?.trim() ?? '';
    this.offerLink = link;
    this.newClientName = project.clientId ? undefined : draft.clientName;
    this.newClientIsFinal = project.clientId ? undefined : draft.clientIsFinal;
    this.newMiddlemanName = project.middlemanId ? undefined : draft.middlemanName;
    this.newSourceName = project.sourceId ? undefined : draft.sourceName;
    this.projectForm.patchValue({
      role: project.role,
      description: preservedDescription,
      techStack: project.techStack ?? '',
      pricingKind: project.pricingKind ?? 'REGIE',
      fixedBudget: project.fixedBudget ?? '',
      dailyRate: project.dailyRate,
      workMode: project.workMode ?? '',
      remoteDaysPerMonth: project.remoteDaysPerMonth ?? '',
      workAddress: project.workAddress ?? '',
      startDate: fromIsoDate(project.startDate),
      durationInMonths: project.durationInMonths ?? '',
      link: project.link || existingLink || this.initialLink || '',
      clientId: project.clientId ?? NEW_RECORD,
      ...(project.middlemanId || draft.middlemanName ? { middlemanId: project.middlemanId ?? NEW_RECORD } : {}),
      sourceId: project.sourceId ?? NEW_RECORD
    });
    this.followPricingKind(project.pricingKind ?? 'REGIE');
    this.projectForm.markAsDirty();
  }

  /** Puts the rate the AI suggested in the daily rate field. */
  useSuggestedRate(rate: number): void {
    this.projectForm.patchValue({ dailyRate: rate });
    this.projectForm.controls['dailyRate'].markAsDirty();
  }

  /** Opens the AI reader of a pasted job posting (prefilled when extension text was captured), then fills the form in. */
  readPosting(prefill?: string | null): void {
    const initialText = (prefill ?? this.capturedPosting ?? '').trim();
    const data: AiPostingDialogData | undefined = initialText ? { initialText } : undefined;
    this.dialog.open(AiPostingDialogComponent, { width: '720px', maxWidth: '95vw', autoFocus: 'textarea', data }).afterClosed()
      .pipe(takeUntil(this.destroy$)).subscribe((result?: AiPostingResult) => {
        if (result) {
          this.fillFromPosting(result);
        }
      });
  }

  /** Reads `#posting=...` from the URL fragment (or legacy `?posting=`), stripping it from the address bar so reloads stay clean. */
  private readCapturedPosting(): string | null {
    const fragment = this.route.snapshot.fragment;
    let raw: string | null = null;
    if (fragment) {
      const params = new URLSearchParams(fragment);
      raw = params.get('posting');
      if (raw !== null) {
        const pathWithoutHash = this.location.path(false);
        this.location.replaceState(pathWithoutHash);
      }
    }
    if (!raw) {
      raw = this.route.snapshot.queryParamMap.get('posting');
    }
    const trimmedText = raw?.trim() ?? '';
    return trimmedText || null;
  }

  /**
   * A posting read by AI fills the form in as a posting of another site does: when an ESN posts a mission and names
   * the end client, both the final client and the ESN middleman are preserved (matching existing workspace clients first).
   * When AI is skipped, the raw text is placed directly into the description field.
   */
  private fillFromPosting({ posting, text }: AiPostingResult): void {
    if (!posting) {
      this.projectForm.patchValue({ description: text });
      this.projectForm.markAsDirty();
      return;
    }
    const trimName = (v: string | null | undefined): string | undefined => {
      const cleaned = v?.trim();
      return cleaned ? cleaned.slice(0, 200) : undefined;
    };
    const matchClient = (list: ClientDto[], name: string | undefined): ClientDto | undefined => {
      if (!name) { return undefined; }
      const lower = name.toLowerCase();
      return list.find(c => c.companyName.trim().toLowerCase() === lower);
    };

    const company = trimName(posting.company);
    const endClient = trimName(posting.endClient);
    const hasBoth = Boolean(posting.companyIsIntermediary && endClient && company && endClient.toLowerCase() !== company.toLowerCase());

    const clientName = (posting.companyIsIntermediary ? endClient : undefined) ?? company ?? endClient ??
      this.translate.instant('ai.posting.unknownCompany');
    const clientIsFinal = hasBoth ? true : (posting.companyIsIntermediary ? false : (company ? true : undefined));
    const matchedClient = matchClient(clientIsFinal === false ? this.intermediaries : this.clients, clientName)
      ?? matchClient([...this.clients, ...this.intermediaries], clientName);

    const middlemanName = hasBoth ? company : undefined;
    const matchedMiddleman = matchClient(this.intermediaries, middlemanName);

    const summary = posting.summary?.trim();
    const description = summary && !text.includes(summary) ? `${summary}\n\n${text}` : text;

    const project = {
      role: posting.role ?? '', description, techStack: posting.techStack.join(', '), dailyRate: posting.dailyRate ?? undefined,
      pricingKind: posting.pricingKind ?? undefined, fixedBudget: posting.fixedBudget ?? undefined,
      workMode: posting.workMode ?? undefined, remoteDaysPerMonth: posting.remoteDaysPerMonth ?? undefined,
      workAddress: posting.place ?? undefined, startDate: posting.startDate ?? undefined, durationInMonths: posting.durationInMonths ?? undefined,
      clientId: matchedClient?.id,
      middlemanId: matchedMiddleman?.id
    } as ProjectDto;
    this.fillFromOffer({ status: 'POSTING', siteName: this.translate.instant('ai.posting.site'),
      draft: {
        project,
        clientName,
        ...(clientIsFinal !== undefined ? { clientIsFinal } : {}),
        ...(middlemanName && !matchedMiddleman ? { middlemanName } : {}),
        sourceName: this.translate.instant('ai.posting.sourceName')
      } });
  }

  /** Keeps what the offer filled in, as a new opportunity of its own. */
  unlinkOffer(): void {
    const { clientId, middlemanId, sourceId } = this.projectForm.value;
    this.projectForm.patchValue({
      clientId: clientId === NEW_RECORD ? null : clientId,
      middlemanId: middlemanId === NEW_RECORD ? null : middlemanId,
      sourceId: sourceId === NEW_RECORD ? null : sourceId
    });
    this.offerLink = undefined;
    this.newClientName = undefined;
    this.newClientIsFinal = undefined;
    this.newMiddlemanName = undefined;
    this.newSourceName = undefined;
  }

  onCancel(): void {
    if (this.isEditMode && this.projectId) {
      this.backNavigation.leaveForm(['/projects', this.projectId], `/projects/${this.projectId}`);
    } else {
      this.backNavigation.back(['/projects']);
    }
  }

  getFieldError(fieldName: string): string {
    return fieldError(this.projectForm.get(fieldName), this.translate);
  }

  get pageTitle(): string {
    return this.isEditMode ? this.translate.instant('projects.form.editTitle') : this.translate.instant('projects.form.newTitle');
  }

  get submitButtonText(): string {
    return this.isEditMode ? this.translate.instant('common.edit') : this.translate.instant('common.create');
  }

  setMaxWorkableDays(): void {
    const now = new Date();
    const year = now.getMonth() >= 10 ? now.getFullYear() + 1 : now.getFullYear();
    const maxDays = this.getMaxWorkableDays(year);
    this.projectForm.get('daysPerYear')?.setValue(maxDays);
  }

  private getMaxWorkableDays(year: number): number {
    let businessDays = 0;
    const date = new Date(year, 0, 1);
    while (date.getFullYear() === year) {
      const day = date.getDay();
      if (day !== 0 && day !== 6) {
        businessDays++;
      }
      date.setDate(date.getDate() + 1);
    }

    const holidays = this.getFrenchPublicHolidays(year);
    let holidaysOnBusinessDays = 0;
    for (const holiday of holidays) {
      const day = holiday.getDay();
      if (day !== 0 && day !== 6) {
        holidaysOnBusinessDays++;
      }
    }

    return businessDays - holidaysOnBusinessDays;
  }

  private getFrenchPublicHolidays(year: number): Date[] {
    const easter = this.computeEasterDate(year);

    const easterMonday = new Date(easter);
    easterMonday.setDate(easterMonday.getDate() + 1);

    const ascension = new Date(easter);
    ascension.setDate(ascension.getDate() + 39);

    const whitMonday = new Date(easter);
    whitMonday.setDate(whitMonday.getDate() + 50);

    return [
      new Date(year, 0, 1),   // New Year
      easterMonday,
      new Date(year, 4, 1),   // Labour Day
      new Date(year, 4, 8),   // Victory Day
      ascension,
      whitMonday,
      new Date(year, 6, 14),  // Bastille Day
      new Date(year, 7, 15),  // Assumption
      new Date(year, 10, 1),  // All Saints
      new Date(year, 10, 11), // Armistice
      new Date(year, 11, 25)  // Christmas
    ];
  }

  private computeEasterDate(year: number): Date {
    const a = year % 19;
    const b = Math.floor(year / 100);
    const c = year % 100;
    const d = Math.floor(b / 4);
    const e = b % 4;
    const f = Math.floor((b + 8) / 25);
    const g = Math.floor((b - f + 1) / 3);
    const h = (19 * a + b - d - g + 15) % 30;
    const i = Math.floor(c / 4);
    const k = c % 4;
    const l = (32 + 2 * e + 2 * i - h - k) % 7;
    const m = Math.floor((a + 11 * h + 22 * l) / 451);
    const month = Math.floor((h + l - 7 * m + 114) / 31) - 1;
    const day = ((h + l - 7 * m + 114) % 31) + 1;
    return new Date(year, month, day);
  }
}
