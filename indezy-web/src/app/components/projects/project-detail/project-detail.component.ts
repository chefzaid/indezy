import { ProjectResourcesComponent } from './project-resources.component';
import { ActivityReportCardComponent } from '../activity-report-card/activity-report-card.component';
import { PurchaseOrdersCardComponent } from '../purchase-orders/purchase-orders-card.component';
import { MissionPortalCardComponent } from '../mission-portal-card/mission-portal-card.component';
import { MissionLogCardComponent } from '../mission-log-card/mission-log-card.component';
import { ForfaitTrackingCardComponent } from '../forfait-tracking-card/forfait-tracking-card.component';
import { SubcontractingCardComponent } from '../subcontracting-card/subcontracting-card.component';
import { TransitionPlaybookCardComponent } from '../transition-playbook-card/transition-playbook-card.component';
import { ReferralCardComponent } from '../referral-card/referral-card.component';
import { ProjectLinkComponent } from '../../../shared/components/project-link/project-link.component';
import { Component, OnInit, OnDestroy, ChangeDetectionStrategy, HostListener, LOCALE_ID, Injector, ViewChild, inject } from '@angular/core';
import { CommonModule, formatDate } from '@angular/common';
import { RouterModule, Router, ActivatedRoute } from '@angular/router';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatChipsModule } from '@angular/material/chips';
import { MatTooltipModule } from '@angular/material/tooltip';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatDividerModule } from '@angular/material/divider';
import { MatMenuModule, MatMenuTrigger } from '@angular/material/menu';
import { Subject, Subscription, takeUntil } from 'rxjs';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { NetworkShare, ShareToNetworkComponent } from '../../network/share/share-to-network.component';
import { milestoneShare, projectShare } from '../../network/share/network-shares';

import { ProjectService } from '../../../services/project/project.service';
import {
  buildProjectRatingStars,
  computeNonSolicitationEndDate,
  computeProjectTotalRevenue,
  mergeProjectContractChecks,
  resolveProjectWorkModeKey
} from './project-detail-actions.helper';
import {
  confirmAndDeleteProject,
  openProjectAiDebriefDialog,
  openProjectAiFitDialog,
  openProjectAiInterviewDialog,
  openProjectAiMessageDialog,
  openProjectAiNegotiationDialog,
  openProjectProspectDialog,
  openProjectRenameTagDialog
} from './project-detail-ai-and-steps.helper';
import {
  ProjectDetailHost,
  runLoadProjectDetail,
  runLoadProjectMatch,
  runPersistProjectStatus,
  runRefreshProjectAfterStep
} from './project-detail-lifecycle.helper';
import {
  DEFAULT_DAYS_PER_YEAR,
  OfferMatch,
  PROJECT_STATUS_COLORS,
  PROJECT_STATUS_ICONS,
  ProjectDto,
  ProjectStatus,
  isRefusedStatus,
  Refusal
} from '../../../models';
import { fromIsoDate, resolvedLocale } from '../../../shared/locale/app-locale';
import {
  KanbanRefusalDialogComponent,
  KanbanRefusalDialogData
} from '../../kanban-refusal-dialog/kanban-refusal-dialog.component';
import { MissionEndActionComponent } from '../mission-end-action/mission-end-action.component';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { MatDialog } from '@angular/material/dialog';
import { parseTechTags, skillMatchScore } from '../../../shared/utils/skill-match';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { AuthService } from '../../../services/auth/auth.service';
import { ProjectJournalComponent } from '../project-journal/project-journal.component';
import { ProjectArchiveActionComponent } from '../project-archive-action/project-archive-action.component';
import { ProjectEmailButtonComponent } from '../project-email/project-email-button.component';
import { ProjectStepsCardComponent } from './project-steps-card/project-steps-card.component';

import { PaymentDelayComponent } from '../../../shared/components/payment-delay/payment-delay.component';
import { ProjectCommuteComponent } from './project-commute/project-commute.component';
import { ContractChecklistComponent } from './contract-checklist/contract-checklist.component';
import { NonSolicitationNoticeComponent } from './non-solicitation-notice/non-solicitation-notice.component';
import { CompanyHealthComponent } from '../../../shared/components/company-health/company-health.component';
import { CompanyReputationBadgeComponent } from '../../../shared/components/company-reputation-badge/company-reputation-badge.component';
import { DossierButtonComponent } from '../../profile/dossier-button/dossier-button.component';
import { OfferPackComponent } from '../../offers/offer-pack/offer-pack.component';
import { CvVersionsComponent } from '../cv-versions/cv-versions.component';
import { AiChatComponent } from './ai-chat/ai-chat.component';
import { TranslatedTitleStrategy } from '../../../shared/services/translated-title.strategy';
import { BackNavigationService } from '../../../shared/services/back-navigation.service';
import { countKey } from '../../../shared/utils/count-key';
import { LeavesUnsaved, warnIfUnsaved } from '../../../shared/guards/unsaved-changes.guard';

@Component({
    selector: 'app-project-detail',
    imports: [AiChatComponent, DossierButtonComponent, OfferPackComponent, CvVersionsComponent, CompanyHealthComponent, CompanyReputationBadgeComponent, ProjectCommuteComponent, ContractChecklistComponent, NonSolicitationNoticeComponent, PaymentDelayComponent,
        ProjectLinkComponent, ShareToNetworkComponent,
        ProjectResourcesComponent,
        ProjectStepsCardComponent,
        ActivityReportCardComponent,
        PurchaseOrdersCardComponent, MissionPortalCardComponent, MissionLogCardComponent, ForfaitTrackingCardComponent, SubcontractingCardComponent, TransitionPlaybookCardComponent, ReferralCardComponent,
        ProjectArchiveActionComponent,
        ProjectEmailButtonComponent,
        MissionEndActionComponent,
        CommonModule,
        RouterModule,
        MatCardModule,
        MatButtonModule,
        MatIconModule,
        MatChipsModule,
        MatProgressSpinnerModule,
        MatDividerModule,
        MatMenuModule,
        MatTooltipModule,
        TranslateModule,
        ProjectJournalComponent
    ],
    templateUrl: './project-detail.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    styleUrls: ['./project-detail.component.scss']
})
export class ProjectDetailComponent implements OnInit, OnDestroy, LeavesUnsaved {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  /** Names the browser tab after the record shown. */
  private readonly pageTitle = inject(TranslatedTitleStrategy);
  private readonly backNavigation = inject(BackNavigationService);
  @ViewChild('statusTrigger') private statusTrigger?: MatMenuTrigger;
  @ViewChild(ActivityReportCardComponent) private activityReportCard?: ActivityReportCardComponent;
  @ViewChild(ProjectStepsCardComponent) private stepsCard?: ProjectStepsCardComponent;

  hasUnsavedChanges(): boolean {
    return this.activityReportCard?.dirty ?? false;
  }

  @HostListener('window:beforeunload', ['$event'])
  warnBeforeUnload(event: BeforeUnloadEvent): void {
    warnIfUnsaved(this, event);
  }
  private readonly injector = inject(Injector);
  project?: ProjectDto;
  /** A declined opportunity as a mission to pass on in the network, its client left out. */
  readonly networkShare = (): NetworkShare => projectShare(this.project!, this.translate.instant('network.share.declinedIntro'));
  /** A won opportunity as a milestone, "Mission signée", its client left out. */
  readonly signedShare = (): NetworkShare => milestoneShare(this.translate.instant('network.share.signed', { role: this.project!.role }));
  isLoading = false;
  projectId?: number;
  isUpdatingStatus = false;

  readonly statusOptions = Object.values(ProjectStatus);
  readonly statusColors = PROJECT_STATUS_COLORS;
  readonly statusIcons = PROJECT_STATUS_ICONS;
  private readonly locale = inject(LOCALE_ID);

  private readonly destroy$ = new Subject<void>();
  /** The record being read, dropped when another one is asked: its answer coming later never shows it in the other's place. */
  private reading?: Subscription;

  constructor(
    private readonly projectService: ProjectService,
    private readonly router: Router,
    private readonly route: ActivatedRoute,
    private readonly notificationService: NotificationService,
    private readonly translate: TranslateService,
    private readonly confirmDialog: ConfirmDialogService,
    private readonly userManagementService: UserManagementService,
    private readonly authService: AuthService,
    private readonly dialog: MatDialog
  ) {}

  userSkills: string[] = [];
  /** Backend 4-axis weighted profile match (skills with aliases, rate, place, availability). */
  projectMatch: OfferMatch | null = null;
  /** Whether the inline AI Application Pack panel is open for this opportunity. */
  showApplicationPack = false;

  /** The opportunity's tech stack as individual skill tags. */
  getTechTags(): string[] {
    return parseTechTags(this.project?.techStack);
  }

  /** Match score (0–100) of the opportunity against the freelancer's profile (4-axis backend match when available). */
  getMatchScore(): number {
    if (this.projectMatch) {
      return this.projectMatch.score;
    }
    return skillMatchScore(this.project?.techStack, this.userSkills);
  }

  toggleApplicationPack(): void {
    this.showApplicationPack = !this.showApplicationPack;
  }

  onPackSaved(): void {
    this.showApplicationPack = false;
    this.loadProject();
  }

  onProjectChanged(): void {
    this.loadProject();
  }

  private skillsSub?: import('rxjs').Subscription;

  private loadUserSkills(): void {
    this.skillsSub?.unsubscribe();
    this.skillsSub = this.userManagementService.getUserProfile(true)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: profile => this.userSkills = profile.skills ?? [],
        error: () => { /* match score simply stays at 0 when skills can't be loaded */ }
      });
  }

  /** Renames one of the opportunity's tags across every project. */
  openRenameTag(): void {
    const tags = this.getTechTags();
    const freelanceId = this.authService.getUser()?.id;
    if (tags.length === 0 || !freelanceId) {
      return;
    }
    openProjectRenameTagDialog(
      this.dialog, this.projectService, this.notificationService, this.destroy$, freelanceId, tags, () => this.loadProject()
    );
  }

  /** Opens the AI analysis of how well this opportunity fits the profile. */
  weighFit(): void {
    if (this.project?.id) {
      openProjectAiFitDialog(this.dialog, this.project.id)?.afterClosed()?.pipe(takeUntil(this.destroy$)).subscribe(changed => {
        if (changed) {
          this.loadProject();
        }
      });
    }
  }

  /** Opens the AI preparation of this opportunity's next interview. */
  prepareInterview(): void {
    if (this.project?.id) {
      openProjectAiInterviewDialog(this.dialog, this.project.id)?.afterClosed()?.pipe(takeUntil(this.destroy$)).subscribe(changed => {
        if (changed) {
          this.stepsCard?.loadSteps();
        }
      });
    }
  }

  /** Opens the AI debrief of an interview: what comes next, the steps read again once the next round was added. */
  debriefInterview(): void {
    if (this.project?.id) {
      openProjectAiDebriefDialog(this.dialog, this.project).afterClosed().pipe(takeUntil(this.destroy$)).subscribe(added => {
        if (added) {
          this.loadProject();
          this.stepsCard?.loadSteps();
        }
      });
    }
  }

  /** Opens the AI preparation of this opportunity's rate negotiation. */
  prepareNegotiation(): void {
    if (this.project?.id) {
      openProjectAiNegotiationDialog(this.dialog, this.project.id)?.afterClosed()?.pipe(takeUntil(this.destroy$)).subscribe(changed => {
        if (changed) {
          this.loadProject();
        }
      });
    }
  }

  /** Opens the AI drafter of a message about this opportunity, the kind chosen from its stage. */
  draftMessage(): void {
    if (this.project?.id) {
      openProjectAiMessageDialog(this.dialog, this.project);
    }
  }

  ngOnInit(): void {
    this.route.params.pipe(takeUntil(this.destroy$)).subscribe(params => {
      if (params['id']) {
        this.projectId = +params['id'];
        this.loadProject();
      }
    });
    this.loadUserSkills();
  }

  ngOnDestroy(): void {
    this.destroy$.next();
    this.destroy$.complete();
  }

  private detailHost(): ProjectDetailHost {
    const self = this;
    const host: ProjectDetailHost = {
      get project(): ProjectDto | undefined { return self.project; },
      set project(v: ProjectDto | undefined) { self.project = v; },
      get projectId(): number | undefined { return self.projectId; },
      get projectMatch(): OfferMatch | null { return self.projectMatch; },
      set projectMatch(v: OfferMatch | null) { self.projectMatch = v; },
      get showApplicationPack(): boolean { return self.showApplicationPack; },
      set showApplicationPack(v: boolean) { self.showApplicationPack = v; },
      get isLoading(): boolean { return self.isLoading; },
      set isLoading(v: boolean) { self.isLoading = v; },
      get isUpdatingStatus(): boolean { return self.isUpdatingStatus; },
      set isUpdatingStatus(v: boolean) { self.isUpdatingStatus = v; },
      openStatusMenu: () => self.statusTrigger?.openMenu(),
      loadProject: () => self.loadProject(),
      loadProjectMatch: () => self.loadProjectMatch()
    };
    return host;
  }

  private loadProject(): void {
    if (!this.projectId) { return; }
    this.reading?.unsubscribe();
    this.matchSub?.unsubscribe();
    this.reading = runLoadProjectDetail(this.detailHost(), {
      projectService: this.projectService,
      pageTitle: this.pageTitle,
      route: this.route,
      router: this.router,
      dialog: this.dialog,
      notifications: this.notificationService,
      injector: this.injector,
      destroy$: this.destroy$
    });
  }

  private matchSub?: Subscription;

  private loadProjectMatch(): void {
    this.matchSub?.unsubscribe();
    this.matchSub = runLoadProjectMatch(this.detailHost(), this.projectService, this.destroy$);
  }

  /** Moves the opportunity to another pipeline stage, asking why when it is abandoned or withdrawn. */
  changeStatus(status: ProjectStatus): void {
    if (!this.project?.id || status === this.project.status || this.isUpdatingStatus) { return; }
    if (status !== ProjectStatus.LOST && status !== ProjectStatus.WITHDRAWN) {
      this.persistStatus(status);
      return;
    }
    const dialogData: KanbanRefusalDialogData = { role: this.project.role, status };
    KanbanRefusalDialogComponent.open(this.dialog, dialogData)
      .afterClosed()
      .pipe(takeUntil(this.destroy$))
      .subscribe((refusal?: Refusal) => {
        if (refusal) {
          this.persistStatus(status, refusal);
        }
      });
  }

  private persistStatus(status: ProjectStatus, refusal?: Refusal): void {
    runPersistProjectStatus(
      this.detailHost(), this.projectService, this.notificationService, this.translate, this.destroy$, status, refusal
    );
  }

  private refreshSub?: Subscription;

  /** Step counters on the project come from the server; reload project after a step change. */
  refreshAfterStepChange(): void {
    this.refreshSub?.unsubscribe();
    this.refreshSub = runRefreshProjectAfterStep(this.detailHost(), this.projectService, this.notificationService, this.destroy$);
  }

  onBack(): void {
    this.backNavigation.back(['/projects']);
  }

  onEdit(): void {
    if (this.project) {
      void this.router.navigate(['/projects', this.project.id, 'edit']);
    }
  }

  onDelete(): void {
    if (!this.project) { return; }
    confirmAndDeleteProject(
      this.confirmDialog, this.projectService, this.notificationService, this.destroy$,
      this.project, () => this.isDeleting, deleting => { this.isDeleting = deleting; },
      () => { void this.router.navigate(['/projects']); }
    );
  }

  isDeleting = false;

  // Utility methods
  getWorkModeLabel(workMode?: string): string {
    return this.translate.instant(resolveProjectWorkModeKey(workMode));
  }

  getRatingStars(rating?: number): string[] {
    return buildProjectRatingStars(rating);
  }

  readonly refused = isRefusedStatus;

  /** Turned down: the prospection emails to the ESN contacts open at once, to find the next mission. */
  prospect(): void {
    openProjectProspectDialog(this.dialog);
  }

  getStatusColor(status?: ProjectStatus): string {
    return this.statusColors[status ?? ProjectStatus.CONTACT];
  }

  formatDate(dateString?: string): string {
    const date = fromIsoDate(dateString);
    if (!date) { return this.translate.instant('common.notSpecified'); }
    return formatDate(date, 'mediumDate', resolvedLocale(this.translate, this.locale));
  }

  onContractChecksChanged(updated: ProjectDto): void {
    if (this.project) {
      this.project = mergeProjectContractChecks(this.project, updated);
    }
  }

  /** Computed expiry date (ISO yyyy-MM-dd) of the mission's non-solicitation clause when its last day is known. */
  nonSolicitationEndsOn(): string | null {
    return computeNonSolicitationEndDate(this.project);
  }

  calculateTotalRevenue(): number {
    return computeProjectTotalRevenue(this.project, DEFAULT_DAYS_PER_YEAR);
  }

}
