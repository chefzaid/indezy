import { Component, OnInit, OnDestroy, ChangeDetectionStrategy, inject, HostListener } from '@angular/core';
import { Router, ActivatedRoute } from '@angular/router';
import { ReactiveFormsModule, FormBuilder, FormGroup, Validators } from '@angular/forms';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { MatAutocompleteModule } from '@angular/material/autocomplete';
import { Subject, catchError, debounceTime, distinctUntilChanged, of, switchMap, takeUntil } from 'rxjs';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { ClientService } from '../../../services/client/client.service';
import { AuthService } from '../../../services/auth/auth.service';
import { ActivityReportLayout, ClientDto, CreateClientDto, DocumentLanguage } from '../../../models';
import { NotificationService } from '../../../services/notification/notification.service';
import { billingId, compactId } from '../../../shared/utils/billing-validators';
import { trimmed } from '../../../shared/utils/trimmed-email';
import { fieldError } from '../../../shared/utils/form-errors';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { Company, CompanyService } from '../../../services/company/company.service';
import { LeavesUnsaved, warnIfUnsaved } from '../../../shared/guards/unsaved-changes.guard';
import { FREE_TEXT_MAX } from '../../../shared/utils/text-limits';
import { BackNavigationService } from '../../../shared/services/back-navigation.service';

@Component({
    selector: 'app-client-form',
    imports: [PageHeaderComponent, 
    ReactiveFormsModule,
    MatCardModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    MatButtonModule,
    MatIconModule,
    MatProgressSpinnerModule,
    MatSlideToggleModule,
    MatAutocompleteModule,
    TranslateModule
],
    templateUrl: './client-form.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    styleUrls: ['./client-form.component.scss']
})
export class ClientFormComponent implements OnInit, OnDestroy, LeavesUnsaved {
  readonly freeTextMax = FREE_TEXT_MAX;
  /** Set once saved: the page is then left without asking. */
  private saved = false;

  /** Whether what was typed would be lost by leaving: the form changed and not saved. */
  hasUnsavedChanges(): boolean {
    return !this.saved && this.clientForm.dirty;
  }

  @HostListener('window:beforeunload', ['$event'])
  warnBeforeUnload(event: BeforeUnloadEvent): void {
    warnIfUnsaved(this, event);
  }

  clientForm: FormGroup;
  isEditMode = false;
  isLoading = false;
  isSaving = false;
  clientId?: number;
  private loadedClient?: ClientDto;

  ratingOptions = [1, 2, 3, 4, 5];
  readonly reportLayouts: ActivityReportLayout[] = ['DAILY_TABLE', 'CALENDAR_GRID'];
  readonly reportLanguages: DocumentLanguage[] = ['FR', 'EN'];

  private readonly destroy$ = new Subject<void>();
  private readonly companyService = inject(CompanyService);
  private readonly backNavigation = inject(BackNavigationService);
  /** The directory's companies matching the name typed. */
  companies: Company[] = [];
  /** The name of the company last picked, not looked up again. */
  private pickedName: string | null = null;
  private loadClientSub?: import('rxjs').Subscription;

  constructor(
    private readonly fb: FormBuilder,
    private readonly clientService: ClientService,
    private readonly authService: AuthService,
    private readonly router: Router,
    private readonly route: ActivatedRoute,
    private readonly notificationService: NotificationService,
    private readonly translate: TranslateService
  ) {
    this.clientForm = this.createForm();
  }

  ngOnInit(): void {
    this.route.params.pipe(takeUntil(this.destroy$)).subscribe(params => {
      this.loadClientSub?.unsubscribe();
      if (params['id']) {
        this.clientId = +params['id'];
        this.isEditMode = true;
        this.loadClient(this.clientId);
      } else {
        this.clientId = undefined;
        this.isEditMode = false;
        this.loadedClient = undefined;
        this.isLoading = false;
        this.clientForm.reset({
          companyName: '', city: '', address: '', domain: '', notes: '', isFinal: true, rating: null,
          isBlacklisted: false, blacklistReason: '', siren: '', vatNumber: '', activityReportTitle: '',
          activityReportLayout: 'DAILY_TABLE', activityReportLanguage: 'FR', activityReportShowsLocation: true,
          activityReportFooter: ''
        }, { emitEvent: false });
      }
    });

    this.clientForm.get('companyName')?.valueChanges.pipe(
      debounceTime(300),
      distinctUntilChanged(),
      switchMap((name: string | null) => (name ?? '').trim().length < 3 || this.isEditMode || name === this.pickedName ? of([]) :
        this.companyService.search(name!.trim()).pipe(catchError(() => of([])))),
      takeUntil(this.destroy$)
    ).subscribe(companies => this.companies = companies);

    // Creating an intermediary or prefilling company name from links such as /clients/new?type=esn&name=Acme
    if (this.route.snapshot.queryParamMap.get('type') === 'esn') {
      this.clientForm.patchValue({ isFinal: false });
    }
    const presetName = this.route.snapshot.queryParamMap.get('name')?.trim();
    if (presetName && !this.isEditMode) {
      this.pickedName = presetName;
      this.clientForm.patchValue({ companyName: presetName }, { emitEvent: false });
    }

    this.clientForm.get('isBlacklisted')?.valueChanges
      .pipe(takeUntil(this.destroy$))
      .subscribe(blacklisted => {
        if (!blacklisted) {
          this.clientForm.get('blacklistReason')?.setValue('', { emitEvent: false });
        }
      });
  }

  ngOnDestroy(): void {
    this.loadClientSub?.unsubscribe();
    this.destroy$.next();
    this.destroy$.complete();
  }

  private createForm(): FormGroup {
    return this.fb.group({
      companyName: ['', [trimmed(Validators.required), trimmed(Validators.minLength(2)), Validators.maxLength(255)]],
      city: ['', [trimmed(Validators.required), Validators.maxLength(255)]],
      address: ['', Validators.maxLength(255)],
      domain: ['', Validators.maxLength(255)],
      notes: [''],
      isFinal: [true, [Validators.required]],
      rating: [null],
      isBlacklisted: [false],
      blacklistReason: [''],
      siren: ['', [billingId('siren')]],
      vatNumber: ['', [billingId('vatNumber')]],
      activityReportTitle: ['', [Validators.maxLength(120)]],
      activityReportLayout: ['DAILY_TABLE'],
      activityReportLanguage: ['FR'],
      activityReportShowsLocation: [true],
      activityReportFooter: ['', [Validators.maxLength(500)]]
    });
  }

  private loadClient(id: number): void {
    this.loadClientSub?.unsubscribe();
    this.isLoading = true;
    this.loadClientSub = this.clientService.getById(id)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: (client) => {
          if (client) {
            this.loadedClient = client;
            this.clientForm.patchValue({
              companyName: client.companyName,
              city: client.city,
              address: client.address,
              domain: client.domain,
              notes: client.notes,
              isFinal: client.isFinal !== false,
              rating: client.rating ?? null,
              isBlacklisted: !!client.isBlacklisted,
              blacklistReason: client.blacklistReason ?? '',
              siren: client.siren ?? '',
              vatNumber: client.vatNumber ?? '',
              activityReportTitle: client.activityReportTitle ?? '',
              activityReportLayout: client.activityReportLayout ?? 'DAILY_TABLE',
              activityReportLanguage: client.activityReportLanguage ?? 'FR',
              activityReportShowsLocation: client.activityReportShowsLocation !== false,
              activityReportFooter: client.activityReportFooter ?? ''
            });
          } else {
            this.notificationService.error('errors.clientNotFound');
            void this.router.navigate(['/clients']);
          }
          this.isLoading = false;
        },
        error: (error) => {
          // The session ended: the login page opens, back to this page once signed in again.
          if (error?.status === 401) {
            this.isLoading = false;
            return;
          }
          console.error('Error loading client:', error);
          this.notificationService.error(error?.status === 404 ? 'errors.clientNotFound' : 'errors.loadingClient');
          this.isLoading = false;
          // Nothing to show or edit: go back to the list instead of an empty page.
          void this.router.navigate(['/clients']);
        }
      });
  }

  onSubmit(): void {
    if (this.clientForm.invalid || this.isSaving) {
      this.clientForm.markAllAsTouched();
      return;
    }
    const freelanceId = this.loadedClient?.freelanceId ?? this.authService.getUser()?.id;
    if (!freelanceId) {
      this.notificationService.error(this.isEditMode ? 'errors.updatingClient' : 'errors.creatingClient');
      return;
    }

    this.isSaving = true;
    const formValue = this.clientForm.value;
    const clientData: CreateClientDto = {
      companyName: formValue.companyName.trim(),
      city: formValue.city.trim(),
      address: formValue.address?.trim() || undefined,
      domain: formValue.domain?.trim() || undefined,
      notes: formValue.notes?.trim() || undefined,
      isFinal: !!formValue.isFinal,
      rating: formValue.rating ?? undefined,
      isBlacklisted: !!formValue.isBlacklisted,
      blacklistReason: formValue.isBlacklisted ? formValue.blacklistReason?.trim() || undefined : undefined,
      siren: compactId(formValue.siren) || undefined,
      vatNumber: compactId(formValue.vatNumber, true) || undefined,
      activityReportTitle: formValue.activityReportTitle?.trim() || undefined,
      activityReportLayout: formValue.activityReportLayout,
      activityReportLanguage: formValue.activityReportLanguage,
      activityReportShowsLocation: !!formValue.activityReportShowsLocation,
      activityReportFooter: formValue.activityReportFooter?.trim() || undefined,
      freelanceId
    };

    const request = this.isEditMode && this.clientId
      ? this.clientService.update(this.clientId, { ...clientData, id: this.clientId, version: this.loadedClient?.version })
      : this.clientService.create(clientData);

    request.pipe(takeUntil(this.destroy$)).subscribe({
      next: (saved) => {
        this.notificationService.success(this.isEditMode ? 'clients.updateSuccess' : 'clients.createSuccess');
        const savedId = saved?.id ?? this.clientId;
        this.saved = true;
        if (savedId) {
          this.backNavigation.leaveForm(['/clients', savedId], `/clients/${savedId}`);
        } else {
          this.backNavigation.leaveForm(['/clients'], '/clients');
        }
      },
      error: (error) => {
        console.error('Error saving client:', error);
        if (this.isEditMode && error?.status === 409) {
          // Changed meanwhile (another tab, another device): offer one-click reload of the latest version.
          this.notificationService.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
            .pipe(takeUntil(this.destroy$))
            .subscribe(() => {
              if (this.clientId) {
                this.clientForm.markAsPristine();
                this.loadClient(this.clientId);
              }
            });
        } else {
          this.notificationService.error(this.isEditMode ? 'errors.updatingClient' : 'errors.creatingClient');
        }
        this.isSaving = false;
      }
    });
  }

  onCancel(): void {
    if (this.isEditMode && this.clientId) {
      this.backNavigation.leaveForm(['/clients', this.clientId], `/clients/${this.clientId}`);
    } else {
      this.backNavigation.back(['/clients']);
    }
  }

  getFieldError(fieldName: string): string {
    return fieldError(this.clientForm.get(fieldName), this.translate);
  }

  /** Fills the form in from the company picked in the directory, leaving blank what it does not know. */
  pickCompany(company: Company): void {
    this.pickedName = company.name;
    this.clientForm.patchValue({
      companyName: company.name,
      siren: company.siren,
      vatNumber: company.vatNumber ?? this.clientForm.value.vatNumber,
      address: company.address ? [company.address, [company.postalCode, titleCase(company.city)].filter(Boolean).join(' ')].join('\n')
        : this.clientForm.value.address,
      city: titleCase(company.city) || this.clientForm.value.city
    });
    this.companies = [];
  }
}

/** "SAINT-DENIS" → "Saint-Denis": the directory writes towns in capitals. */
function titleCase(value: string | null | undefined): string {
  return (value ?? '').toLowerCase().replace(/(^|[\s'-])\p{L}/gu, letter => letter.toUpperCase());
}

