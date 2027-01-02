import { ChangeDetectionStrategy, Component, DestroyRef, HostListener, OnInit, QueryList, ViewChildren, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { DatePipe } from '@angular/common';
import { RouterModule } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { CommuteService } from '../../services/commute/commute.service';
import { saveBlob } from '../../shared/utils/download-file';

import { ProjectDto, ProjectStatus } from '../../models';
import { AuthService } from '../../services/auth/auth.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ProjectService } from '../../services/project/project.service';
import { missionLastDay } from '../../services/project/project-filter.util';
import { LoadingComponent } from '../../shared/components/loading/loading.component';
import { LoadFailedComponent } from '../../shared/components/load-failed/load-failed.component';
import { PageHeaderComponent } from '../../shared/components/page-header/page-header.component';
import { toIsoDate } from '../../shared/locale/app-locale';
import { ActivityReportCardComponent } from '../projects/activity-report-card/activity-report-card.component';
import { MissionEndActionComponent } from '../projects/mission-end-action/mission-end-action.component';
import { LeavesUnsaved, warnIfUnsaved } from '../../shared/guards/unsaved-changes.guard';

/**
 * The missions in progress, each with its activity report of the month to fill in and send, and the button that ends
 * it once it is over (`activeMissions` says which).
 */
@Component({
  selector: 'app-activity-reports',
  imports: [DatePipe, RouterModule, MatButtonModule, MatIconModule, MatMenuModule, TranslateModule, LoadingComponent, LoadFailedComponent, PageHeaderComponent,
    ActivityReportCardComponent, MissionEndActionComponent],
  templateUrl: './activity-reports.component.html',
  styleUrls: ['./activity-reports.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class ActivityReportsComponent implements OnInit, LeavesUnsaved {
  @ViewChildren(ActivityReportCardComponent) private reportCards?: QueryList<ActivityReportCardComponent>;
  missions: ProjectDto[] = [];
  isLoading = true;
  loadFailed = false;

  hasUnsavedChanges(): boolean {
    return this.reportCards?.some(card => card.dirty) ?? false;
  }

  @HostListener('window:beforeunload', ['$event'])
  warnBeforeUnload(event: BeforeUnloadEvent): void {
    warnIfUnsaved(this, event);
  }

  private readonly authService = inject(AuthService);
  private readonly projectService = inject(ProjectService);
  private readonly notificationService = inject(NotificationService);
  private readonly commuteService = inject(CommuteService);
  private readonly translate = inject(TranslateService);
  /** This year and the last, whose kilometres the accountant asks for. */
  readonly exportYears = [new Date().getFullYear(), new Date().getFullYear() - 1];
  exporting = false;

  /** Downloads a year's professional kilometres, in the interface's language. */
  exportKilometres(year: number): void {
    const freelanceId = this.authService.getUser()?.id;
    if (!freelanceId || this.exporting) {
      return;
    }
    this.exporting = true;
    const english = this.translate.getCurrentLang() === 'en';
    this.commuteService.exportKilometres(freelanceId, year, english ? 'EN' : 'FR').pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: blob => {
        this.exporting = false;
        saveBlob(blob, `${english ? 'kilometres' : 'kilometres-pro'}-${year}.csv`);
      },
      error: () => {
        this.exporting = false;
        this.notificationService.error('activityReportsPage.kilometresError');
      }
    });
  }

  ngOnInit(): void {
    this.load();
  }

  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  load(): void {
    const freelanceId = this.authService.getUser()?.id;
    if (!freelanceId) {
      this.isLoading = false;
      return;
    }
    this.loadSub?.unsubscribe();
    this.isLoading = true;
    this.loadFailed = false;
    this.loadSub = this.projectService.getByFreelanceId(freelanceId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: projects => {
        this.missions = activeMissions(projects, new Date());
        this.isLoading = false;
        this.loadFailed = false;
      },
      error: () => {
        this.isLoading = false;
        this.loadFailed = true;
        this.notificationService.error('activityReportsPage.loadError');
      }
    });
  }

  /** A mission ended or resumed here stays listed until the next visit, so its last report can still be sent. */
  onChanged(saved: ProjectDto): void {
    this.missions = this.missions.map(mission => mission.id === saved.id ? saved : mission);
  }

  /** The day the mission ended, else the last day of its duration (yyyy-MM-dd), if known. */
  lastDay(mission: ProjectDto): string | undefined {
    return missionLastDay(mission);
  }

  /** Its planned end has passed but it was not ended: likely over, or renewed without its duration updated. */
  plannedEndPassed(mission: ProjectDto): boolean {
    const last = missionLastDay(mission);
    return !mission.endedOn && !!last && last < toIsoDate(new Date())!;
  }
}

/**
 * The missions in progress (or ended during the previous month, still open for end-of-month CRA & invoicing) on
 * `today`: won, not archived, started by the end of the current month (or without a start), and not ended before the
 * previous month began. Earliest start first.
 */
export function activeMissions(projects: ProjectDto[], today: Date): ProjectDto[] {
  const previousMonthStart = toIsoDate(new Date(today.getFullYear(), today.getMonth() - 1, 1))!;
  const monthEnd = toIsoDate(new Date(today.getFullYear(), today.getMonth() + 1, 0))!;
  return projects
    .filter(project => project.status === ProjectStatus.WON && !project.archivedAt &&
      (!project.startDate || project.startDate.substring(0, 10) <= monthEnd) &&
      (!project.endedOn || project.endedOn >= previousMonthStart))
    .sort((a, b) => (a.startDate ?? '').localeCompare(b.startDate ?? ''));
}

