import { HttpErrorResponse } from '@angular/common/http';
import { DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormGroup } from '@angular/forms';
import { catchError, forkJoin, of } from 'rxjs';
import { CommuteInfoDto, TravelMode } from '../../../models/commute.models';
import { FreelanceDto, User } from '../../../models';
import { CommuteService } from '../../../services/commute/commute.service';
import { FreelanceService } from '../../../services/freelance/freelance.service';
import { InvoiceService } from '../../../services/invoice/invoice.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { CardCommute, byProject, cardCommutes } from './project-list-commutes';
import { parsePercent } from './project-reversion';

export interface ProjectCommuteReversionHost {
  readonly destroyRef: DestroyRef;
  readonly commuteService: CommuteService;
  readonly freelanceService: FreelanceService;
  readonly invoiceService: InvoiceService;
  readonly notificationService: NotificationService;
  readonly filterForm: FormGroup;
  currentUser: User | null;
  commutesLoaded: boolean;
  isCommuteLoading: boolean;
  commuteTravelMode: TravelMode;
  commuteData: Map<number, CommuteInfoDto>;
  cardCommutes: Map<number, CardCommute>;
  freelanceProfile: FreelanceDto | null;
  reversionRate: number;
  incomeTaxRate: number;
  useCustomRate: boolean;
  socialChargesRate: number;
  knownChargesRate: boolean;
  savingReversion: boolean;
  applyFilters(): void;
}

/**
 * Coordinates commute trip loading/sorting and freelance reversion-rate loading/persistence
 * extracted from {@link ProjectListComponent}.
 */
export class ProjectCommuteReversionHelper {
  private trips: Record<TravelMode, Map<number, CommuteInfoDto>> = { DRIVING: new Map(), TRANSIT: new Map() };
  private savedReversionRate = 55;
  private savedIncomeTaxRate = 5;

  constructor(private readonly host: ProjectCommuteReversionHost) {}

  get reversionDirty(): boolean {
    return this.host.reversionRate !== this.savedReversionRate || this.host.incomeTaxRate !== this.savedIncomeTaxRate;
  }

  onSortByChange(sortBy: string): void {
    if (sortBy === 'commuteTime') {
      this.host.filterForm.patchValue({ sortOrder: 'asc' });
      if (!this.host.commutesLoaded && !this.host.isCommuteLoading) {
        this.loadCommuteData();
      }
    }
  }

  onTravelModeChange(mode: TravelMode): void {
    this.host.commuteTravelMode = mode;
    this.host.commuteData = this.trips[mode];
    this.host.applyFilters();
  }

  private commuteSub?: import('rxjs').Subscription;
  private profileSub?: import('rxjs').Subscription;

  loadCommuteData(): void {
    if (!this.host.currentUser?.id) {
      return;
    }
    this.commuteSub?.unsubscribe();
    this.host.isCommuteLoading = true;
    this.commuteSub = forkJoin({
      DRIVING: this.host.commuteService.getProjectsSortedByCommute(this.host.currentUser.id, 'DRIVING'),
      TRANSIT: this.host.commuteService.getProjectsSortedByCommute(this.host.currentUser.id, 'TRANSIT')
    }).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: results => {
        this.trips = { DRIVING: byProject(results.DRIVING), TRANSIT: byProject(results.TRANSIT) };
        this.host.cardCommutes = cardCommutes(this.trips.DRIVING, this.trips.TRANSIT);
        this.host.commuteData = this.trips[this.host.commuteTravelMode];
        this.host.commutesLoaded = true;
        this.host.isCommuteLoading = false;
        this.host.applyFilters();
      },
      error: error => {
        this.host.isCommuteLoading = false;
        if (this.host.filterForm.get('sortBy')?.value === 'commuteTime') {
          this.host.notificationService.error('projects.commuteLoadError');
        }
        console.error('Error loading commute data:', error);
      }
    });
  }

  loadFreelanceProfile(): void {
    if (!this.host.currentUser?.id) {
      return;
    }
    this.profileSub?.unsubscribe();
    this.profileSub = forkJoin({
      profile: this.host.freelanceService.getById(this.host.currentUser.id).pipe(
        catchError(err => {
          console.error('Error loading freelance profile:', err);
          return of(null);
        })
      ),
      estimate: this.host.invoiceService.contributions().pipe(catchError(() => of(null)))
    }).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(({ profile, estimate }) => {
      if (profile) {
        this.host.freelanceProfile = profile;
        if (profile.reversionRate !== undefined && profile.reversionRate !== null) {
          this.host.reversionRate = profile.reversionRate;
          this.host.useCustomRate = true;
        }
        if (profile.incomeTaxRate !== undefined && profile.incomeTaxRate !== null) {
          this.host.incomeTaxRate = profile.incomeTaxRate;
        }
      }
      if (estimate?.rate !== null && estimate?.rate !== undefined) {
        this.host.socialChargesRate = estimate.rate;
        this.host.knownChargesRate = true;
        if (!this.host.useCustomRate) {
          this.host.reversionRate = Math.max(0, 100 - this.host.socialChargesRate - this.host.incomeTaxRate);
        }
      }
      this.savedReversionRate = this.host.reversionRate;
      this.savedIncomeTaxRate = this.host.incomeTaxRate;
    });
  }

  onReversionRateChange(value: string | number): void {
    const rate = parsePercent(value, 100);
    if (rate === null) {
      return;
    }
    this.host.reversionRate = rate;
    this.host.useCustomRate = true;
  }

  onIncomeTaxRateChange(value: string | number): void {
    const tax = parsePercent(value, 50);
    if (tax === null) {
      return;
    }
    this.host.incomeTaxRate = tax;
    if (!this.host.useCustomRate) {
      this.host.reversionRate = Math.max(0, 100 - this.host.socialChargesRate - tax);
    }
  }

  saveReversionRate(): void {
    if (!this.host.currentUser?.id || !this.host.freelanceProfile || this.host.savingReversion) {
      return;
    }
    this.host.savingReversion = true;
    const updated = {
      ...this.host.freelanceProfile,
      reversionRate: this.host.reversionRate,
      incomeTaxRate: this.host.incomeTaxRate
    };
    this.host.freelanceService.update(this.host.currentUser.id, updated)
      .pipe(takeUntilDestroyed(this.host.destroyRef))
      .subscribe({
        next: saved => {
          this.host.savingReversion = false;
          this.host.freelanceProfile = saved;
          this.savedReversionRate = this.host.reversionRate;
          this.savedIncomeTaxRate = this.host.incomeTaxRate;
          this.host.notificationService.success('projects.reversion.saved', 2000);
        },
        error: (error: unknown) => {
          this.host.savingReversion = false;
          if (error instanceof HttpErrorResponse && error.status === 409) {
            this.host.notificationService.errorWithAction('errors.recordChangedMeanwhile', 'common.reload', 8000)
              .pipe(takeUntilDestroyed(this.host.destroyRef))
              .subscribe(() => this.loadFreelanceProfile());
            return;
          }
          this.host.notificationService.error('projects.reversion.saveError');
        }
      });
  }
}
