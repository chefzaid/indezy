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
import { Component, OnInit, OnDestroy, ChangeDetectionStrategy, HostListener, LOCALE_ID, Injector, ViewChild, afterNextRender, inject } from '@angular/core';
import { CommonModule, formatDate } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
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
import { missionLastDay } from '../../../services/project/project-filter.util';
import {
  InterviewStepDto,
  DEFAULT_DAYS_PER_YEAR,
  OfferMatch,
  PROJECT_STATUS_COLORS,
  PROJECT_STATUS_ICONS,
  ProjectDto,
  ProjectStatus,
  AiMessageKind,
  isRefusedStatus,
  Refusal,
  STEP_STATUS_COLORS,
  StepStatus
} from '../../../models';
import { InterviewStepService } from '../../../services/interview-step/interview-step.service';
import { fromIsoDate } from '../../../shared/locale/app-locale';
import {
  InterviewStepDialogComponent,
  InterviewStepDialogData
} from '../interview-step-dialog/interview-step-dialog.component';
import {
  KanbanRefusalDialogComponent,
  KanbanRefusalDialogData
} from '../../kanban-refusal-dialog/kanban-refusal-dialog.component';
import { MissionEndActionComponent } from '../mission-end-action/mission-end-action.component';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { MatDialog } from '@angular/material/dialog';
import { AiAvailabilityDialogComponent } from '../../../shared/components/ai-availability-dialog/ai-availability-dialog.component';
import { parseTechTags, skillMatchScore } from '../../../shared/utils/skill-match';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { AuthService } from '../../../services/auth/auth.service';
import { RenameTagDialogComponent, RenameTagResult } from '../rename-tag-dialog/rename-tag-dialog.component';
import { ProjectJournalComponent } from '../project-journal/project-journal.component';
import { StepChecklistComponent } from '../step-checklist/step-checklist.component';
import { ProjectArchiveActionComponent } from '../project-archive-action/project-archive-action.component';
import { StepTemplatesComponent } from '../step-templates/step-templates.component';
import { ProjectEmailButtonComponent } from '../project-email/project-email-button.component';
import { ProjectEmailDialogComponent } from '../project-email/project-email-dialog.component';

import { PaymentDelayComponent } from '../../../shared/components/payment-delay/payment-delay.component';
import { ProjectCommuteComponent } from './project-commute/project-commute.component';
import { ContractChecklistComponent } from './contract-checklist/contract-checklist.component';
import { NonSolicitationNoticeComponent } from './non-solicitation-notice/non-solicitation-notice.component';
import { CompanyHealthComponent } from '../../../shared/components/company-health/company-health.component';
import { CompanyReputationBadgeComponent } from '../../../shared/components/company-reputation-badge/company-reputation-badge.component';
import { AiMessageDialogComponent, AiMessageDialogData } from '../../../shared/components/ai-message-dialog/ai-message-dialog.component';
import { AiFitDialogComponent, AiFitDialogData } from '../../../shared/components/ai-fit-dialog/ai-fit-dialog.component';
import { AiInterviewDialogComponent, AiInterviewDialogData } from '../../../shared/components/ai-interview-dialog/ai-interview-dialog.component';
import { AiDebriefDialogComponent, AiDebriefDialogData } from '../../../shared/components/ai-debrief-dialog/ai-debrief-dialog.component';
import { AiNegotiationDialogComponent, AiNegotiationDialogData } from '../../../shared/components/ai-negotiation-dialog/ai-negotiation-dialog.component';
import { DossierButtonComponent } from '../../profile/dossier-button/dossier-button.component';
import { OfferPackComponent } from '../../offers/offer-pack/offer-pack.component';
import { CvVersionsComponent } from '../cv-versions/cv-versions.component';
import { AiChatComponent } from './ai-chat/ai-chat.component';
import { TranslatedTitleStrategy } from '../../../shared/services/translated-title.strategy';
import { BackNavigationService } from '../../../shared/services/back-navigation.service';
import { saveBlob } from '../../../shared/utils/download-file';
import { countKey } from '../../../shared/utils/count-key';
import { LeavesUnsaved, warnIfUnsaved } from '../../../shared/guards/unsaved-changes.guard';

@Component({
    selector: 'app-project-detail',
    imports: [AiChatComponent, DossierButtonComponent, OfferPackComponent, CvVersionsComponent, CompanyHealthComponent, CompanyReputationBadgeComponent, ProjectCommuteComponent, ContractChecklistComponent, NonSolicitationNoticeComponent, PaymentDelayComponent,
        ProjectLinkComponent, ShareToNetworkComponent,
        ProjectResourcesComponent,
        ActivityReportCardComponent,
        PurchaseOrdersCardComponent, MissionPortalCardComponent, MissionLogCardComponent, ForfaitTrackingCardComponent, SubcontractingCardComponent, TransitionPlaybookCardComponent, ReferralCardComponent,
        StepChecklistComponent,
        ProjectArchiveActionComponent,
        StepTemplatesComponent,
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

  steps: InterviewStepDto[] = [];
  isUpdatingStatus = false;

  readonly statusOptions = Object.values(ProjectStatus);
  readonly statusColors = PROJECT_STATUS_COLORS;
  readonly statusIcons = PROJECT_STATUS_ICONS;
  readonly stepStatusOptions = Object.values(StepStatus);
  readonly stepStatusColors = STEP_STATUS_COLORS;
  private readonly locale = inject(LOCALE_ID);
  private readonly interviewStepService = inject(InterviewStepService);

  private readonly destroy$ = new Subject<void>();
  /** The record being read, dropped when another one is asked: its answer coming later never shows it in the other's place. */
  private reading?: Subscription;
  private steps$?: Subscription;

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

  private loadUserSkills(): void {
    this.userManagementService.getUserProfile(true)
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
    this.dialog.open(RenameTagDialogComponent, { data: { tags }, width: '440px', maxWidth: '95vw', autoFocus: false })
      .afterClosed()
      .pipe(takeUntil(this.destroy$))
      .subscribe((result: RenameTagResult | undefined) => {
        if (!result) {
          return;
        }
        this.projectService.renameTag(freelanceId, result.from, result.to)
          .pipe(takeUntil(this.destroy$))
          .subscribe({
            next: count => {
              this.notificationService.success(countKey('projects.skills.renameSuccess', count), 3000, { count });
              this.loadProject();
            },
            error: (error: HttpErrorResponse) =>
              this.notificationService.error(error.status === 400 ? 'projects.skills.renameRefused' : 'projects.skills.renameError')
          });
      });
  }

  /** Opens the AI analysis of how well this opportunity fits the profile. */
  weighFit(): void {
    if (this.project?.id) {
      const data: AiFitDialogData = { projectId: this.project.id };
      this.dialog.open<AiFitDialogComponent, AiFitDialogData, boolean>(AiFitDialogComponent,
        { data, width: '720px', maxWidth: '95vw', autoFocus: false })?.afterClosed()?.subscribe(changed => {
        if (changed) {
          this.loadProject();
        }
      });
    }
  }

  /** Opens the AI preparation of this opportunity's next interview. */
  prepareInterview(): void {
    if (this.project?.id) {
      const data: AiInterviewDialogData = { projectId: this.project.id };
      this.dialog.open<AiInterviewDialogComponent, AiInterviewDialogData, boolean>(AiInterviewDialogComponent,
        { data, width: '720px', maxWidth: '95vw', autoFocus: false })?.afterClosed()?.subscribe(changed => {
        if (changed) {
          this.loadSteps();
        }
      });
    }
  }

  /** Opens the AI debrief of an interview: what comes next, the steps read again once the next round was added. */
  debriefInterview(): void {
    if (this.project?.id) {
      const data: AiDebriefDialogData = { projectId: this.project.id, status: this.project.status, project: this.project };
      this.dialog.open<AiDebriefDialogComponent, AiDebriefDialogData, boolean>(AiDebriefDialogComponent,
        { data, width: '720px', maxWidth: '95vw', autoFocus: 'first-tabbable' }).afterClosed().subscribe(added => {
        if (added) {
          this.loadProject();
          this.loadSteps();
        }
      });
    }
  }

  /** Opens the AI preparation of this opportunity's rate negotiation. */
  prepareNegotiation(): void {
    if (this.project?.id) {
      const data: AiNegotiationDialogData = { projectId: this.project.id };
      this.dialog.open<AiNegotiationDialogComponent, AiNegotiationDialogData, boolean>(AiNegotiationDialogComponent,
        { data, width: '640px', maxWidth: '95vw', autoFocus: false })?.afterClosed()?.subscribe(changed => {
        if (changed) {
          this.loadProject();
        }
      });
    }
  }

  /** Opens the AI drafter of a message about this opportunity, the kind chosen from its stage. */
  draftMessage(): void {
    const project = this.project;
    if (!project?.id) {
      return;
    }
    const kind: AiMessageKind = project.status === ProjectStatus.CONTACT ? 'APPLICATION' :
      isRefusedStatus(project.status) ? 'DECLINE' : 'FOLLOW_UP';
    const data: AiMessageDialogData = { projectId: project.id, kind };
    this.dialog.open(AiMessageDialogComponent, { data, width: '720px', maxWidth: '95vw', autoFocus: false });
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

  private loadProject(): void {
    if (!this.projectId) { return; }
    
    this.isLoading = true;
    this.projectMatch = null;
    this.showApplicationPack = false;
    this.reading?.unsubscribe();
    this.steps$?.unsubscribe();
    this.matchSub?.unsubscribe();
    this.reading = this.projectService.getById(this.projectId)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: (project) => {
          if (project) {
            this.project = project;
            this.pageTitle.nameCurrentPage(project.role, project.clientName);
            this.loadSteps();
            this.loadProjectMatch();
            if (this.route.snapshot.queryParamMap.get('focus') === 'status') {
              afterNextRender(() => this.statusTrigger?.openMenu(), { injector: this.injector });
            }
            // A reminder's link (the rate review before a renewal) opens the email on its template once, then clears the URL param.
            const emailTemplate = this.route.snapshot.queryParamMap.get('email');
            if (emailTemplate) {
              this.dialog.open(ProjectEmailDialogComponent, { data: { ...project, emailTemplate }, width: '640px', maxWidth: '95vw', autoFocus: 'first-tabbable' });
              void this.router.navigate([], { relativeTo: this.route, queryParams: { email: null }, queryParamsHandling: 'merge', replaceUrl: true });
            }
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

  private matchSub?: Subscription;

  private loadProjectMatch(): void {
    if (!this.projectId) { return; }
    const id = this.projectId;
    this.matchSub?.unsubscribe();
    this.matchSub = this.projectService.getMatch?.(id)
      ?.pipe(takeUntil(this.destroy$))
      .subscribe({
        next: (match) => {
          if (this.projectId === id) {
            this.projectMatch = match && typeof match.score === 'number' && Array.isArray(match.skills) ? match : null;
          }
        },
        error: () => {
          if (this.projectId === id) {
            this.projectMatch = null;
          }
        }
      });
  }

  private loadSteps(): void {
    if (!this.projectId) { return; }
    this.steps$?.unsubscribe();
    this.steps$ = this.interviewStepService.getByProjectIdOrderByDate(this.projectId)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: (steps) => this.steps = steps,
        error: () => this.notificationService.error('steps.loadError')
      });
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
    const projectId = this.project!.id!;
    this.isUpdatingStatus = true;
    this.projectService.updateStatus(projectId, status, refusal)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: (updated) => {
          this.project = { ...this.project!, status: updated.status, refusedBy: updated.refusedBy, lostReason: updated.lostReason };
          this.isUpdatingStatus = false;
          this.notificationService.success('projects.detail.statusUpdated', 2500, {
            status: this.translate.instant('projects.statuses.' + updated.status)
          });
        },
        error: () => {
          this.isUpdatingStatus = false;
          this.notificationService.error('errors.movingCard');
        }
      });
  }

  openStepDialog(step?: InterviewStepDto): void {
    if (!this.projectId) { return; }
    const data: InterviewStepDialogData = { projectId: this.projectId, step };
    this.dialog.open(InterviewStepDialogComponent, { data, width: '520px', maxWidth: '95vw', autoFocus: 'first-tabbable' })
      .afterClosed()
      .pipe(takeUntil(this.destroy$))
      .subscribe(saved => {
        if (saved) {
          this.refreshAfterStepChange();
        }
      });
  }

  setStepStatus(step: InterviewStepDto, status: StepStatus): void {
    if (!step.id || step.status === status) { return; }
    this.interviewStepService.updateStatus(step.id, status, step.version)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: () => {
          this.notificationService.success('steps.statusUpdated', 2000);
          this.refreshAfterStepChange();
        },
        error: (error: unknown) => {
          if (error instanceof HttpErrorResponse && error.status === 409) {
            this.notificationService.error('errors.recordChangedMeanwhile', 8000);
            this.refreshAfterStepChange();
            return;
          }
          this.notificationService.error('errors.updatingStep');
        }
      });
  }

  /** Reorders steps in place (useful for undated steps) and persists their positions. */
  moveStep(index: number, delta: -1 | 1): void {
    const target = index + delta;
    if (!this.projectId || target < 0 || target >= this.steps.length) {
      return;
    }
    const next = [...this.steps];
    const [moved] = next.splice(index, 1);
    next.splice(target, 0, moved);
    const ids = next.map(step => step.id).filter((id): id is number => id !== undefined);
    this.steps = next;
    this.interviewStepService.reorder(this.projectId, ids)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: ordered => this.steps = ordered,
        error: () => {
          this.notificationService.error('errors.updatingStep');
          this.loadSteps();
        }
      });
  }

  /** Downloads a dated interview step as a standalone .ics calendar file. */
  downloadStepIcs(step: InterviewStepDto): void {
    if (!step.id || !step.date) {
      return;
    }
    this.interviewStepService.downloadIcs(step.id)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        next: blob => saveBlob(blob, `interview-step-${step.id}.ics`),
        error: () => this.notificationService.error('calendar.exportError')
      });
  }

  deleteStep(step: InterviewStepDto): void {
    if (!step.id) { return; }
    const stepId = step.id;
    this.confirmDialog.confirm({
      messageKey: 'steps.deleteConfirm',
      messageParams: { title: step.title },
      danger: true
    }).subscribe(confirmed => {
      if (!confirmed) { return; }
      this.interviewStepService.delete(stepId)
        .pipe(takeUntil(this.destroy$))
        .subscribe({
          next: () => {
            this.notificationService.success('steps.deletedSuccess', 2000);
            this.refreshAfterStepChange();
          },
          error: () => this.notificationService.error('errors.updatingStep')
        });
    });
  }

  /** Step counters on the project come from the server; reload both after a change. */
  refreshAfterStepChange(): void {
    this.loadSteps();
    if (!this.projectId) { return; }
    this.projectService.getById(this.projectId)
      .pipe(takeUntil(this.destroy$))
      .subscribe({
        // The step is saved: a failed reload keeps the project shown and says its figures may be stale.
        next: project => this.project = project ?? this.project,
        error: () => this.notificationService.error('errors.loadingProject')
      });
  }

  /** Keeps a step saved from its checklist, so its dialog opens with it. */
  replaceStep(saved: InterviewStepDto): void {
    this.steps = this.steps.map(step => step.id === saved.id ? saved : step);
  }

  isStepDone(step: InterviewStepDto): boolean {
    return step.status === StepStatus.VALIDATED;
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
    
    const project = this.project;
    this.confirmDialog.confirm({
      messageKey: 'projects.confirmDelete',
      messageParams: { name: project.role },
      danger: true
    }).subscribe(confirmed => {
      if (!confirmed) {
        return;
      }
      this.projectService.delete(project.id!)
        .pipe(takeUntil(this.destroy$))
        .subscribe({
          next: () => {
            this.notificationService.success('projects.deleteSuccess');
            void this.router.navigate(['/projects']);
          },
          error: (error) => {
            console.error('Error deleting project:', error);
            this.notificationService.error('errors.deletingProject');
          }
        });
    });
  }

  // Utility methods
  getWorkModeLabel(workMode?: string): string {
    switch (workMode) {
      case 'REMOTE': return this.translate.instant('projects.workModes.remote');
      case 'ONSITE': return this.translate.instant('projects.workModes.onsite');
      case 'HYBRID': return this.translate.instant('projects.workModes.hybrid');
      default: return this.translate.instant('common.notSpecified');
    }
  }

  getRatingStars(rating?: number): string[] {
    const stars = [];
    for (let i = 1; i <= 5; i++) {
      stars.push(i <= (rating ?? 0) ? 'star' : 'star_border');
    }
    return stars;
  }

  readonly refused = isRefusedStatus;

  /** Turned down: the prospection emails to the ESN contacts open at once, to find the next mission. */
  prospect(): void {
    this.dialog.open(AiAvailabilityDialogComponent, { width: '720px', maxWidth: '95vw', autoFocus: false, data: { prospect: true } });
  }

  getStatusColor(status?: ProjectStatus): string {
    return this.statusColors[status ?? ProjectStatus.CONTACT];
  }

  formatDate(dateString?: string): string {
    const date = fromIsoDate(dateString);
    if (!date) { return this.translate.instant('common.notSpecified'); }
    return formatDate(date, 'mediumDate', this.locale);
  }

  onContractChecksChanged(updated: ProjectDto): void {
    if (this.project) {
      this.project = {
        ...this.project,
        ...updated,
        contractChecks: updated.contractChecks ?? this.project.contractChecks,
        version: updated.version ?? this.project.version
      };
    }
  }

  /** Computed expiry date (ISO yyyy-MM-dd) of the mission's non-solicitation clause when its last day is known. */
  nonSolicitationEndsOn(): string | null {
    const months = this.project?.nonSolicitationMonths;
    const last = this.project ? missionLastDay(this.project) : undefined;
    if (!months || !last) {
      return null;
    }
    const [y, m, d] = last.split('-').map(Number);
    const target = new Date(Date.UTC(y, m - 1 + months, 1));
    const maxDay = new Date(Date.UTC(target.getUTCFullYear(), target.getUTCMonth() + 1, 0)).getUTCDate();
    target.setUTCDate(Math.min(d, maxDay));
    return target.toISOString().slice(0, 10);
  }

  calculateTotalRevenue(): number {
    if (this.project?.pricingKind === 'FORFAIT' && this.project?.fixedBudget !== null && this.project?.fixedBudget !== undefined) {
      return this.project.fixedBudget;
    }
    if (!this.project?.dailyRate || !this.project?.durationInMonths) { return 0; }
    const daysPerMonth = (this.project.daysPerYear ?? DEFAULT_DAYS_PER_YEAR) / 12;
    return this.project.dailyRate * daysPerMonth * this.project.durationInMonths;
  }

}
