import { ChangeDetectorRef, DestroyRef } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { TranslateService } from '@ngx-translate/core';
import { Subscription, forkJoin } from 'rxjs';
import { AiReviewResponse, SimulationInput, SimulationResult, SimulationScenario } from '../../models';
import { NotificationService } from '../../services/notification/notification.service';
import { SimulatorService } from '../../services/simulator/simulator.service';
import { ConfirmDialogService } from '../../shared/services/confirm-dialog.service';
import { saveBlob } from '../../shared/utils/download-file';

export interface SimulatorScenariosHost {
  readonly api: SimulatorService;
  readonly notifications: NotificationService;
  readonly confirm: ConfirmDialogService;
  readonly translate: TranslateService;
  readonly cdr: ChangeDetectorRef;
  readonly destroyRef: DestroyRef;
  input: SimulationInput;
  scenarios: SimulationScenario[];
  loadingScenarios: boolean;
  savingScenario: boolean;
  scenarioName: string;
  scenarioDescription: string;
  editingScenarioId: number | null;
  editingScenarioVersion: number | undefined;
  editingScenarioFavorite: boolean;
  selectedDiffIds: number[];
  diffResults: { scenario: SimulationScenario; result: SimulationResult }[];
  exportingId: number | null;
  aiLoadingId: number | null;
  aiReview: AiReviewResponse | null;
  aiReviewScenarioName: string;
  runCompare(): void;
  runLab(): void;
}

/**
 * Coordinates saved simulation scenario CRUD, optimistic-locking 409 recovery, diff comparison,
 * PDF/CSV export, and AI fiscal review extracted from {@link SimulatorsComponent}.
 */
export class SimulatorScenariosCoordinator {
  private readonly togglingFavoriteIds = new Set<number>();
  private readonly deletingScenarioIds = new Set<number>();
  private loadSub?: Subscription;
  private diffSub?: Subscription;
  private aiReviewSub?: Subscription;

  constructor(private readonly host: SimulatorScenariosHost) {}

  loadScenarios(): void {
    this.loadSub?.unsubscribe();
    this.host.loadingScenarios = true;
    this.host.cdr.markForCheck();
    this.loadSub = this.host.api.listScenarios().pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: list => {
        this.host.scenarios = list;
        this.host.loadingScenarios = false;
        this.host.cdr.markForCheck();
      },
      error: () => {
        this.host.loadingScenarios = false;
        this.host.cdr.markForCheck();
      }
    });
  }

  isScenarioBusy(id: number): boolean {
    return this.togglingFavoriteIds.has(id)
      || this.deletingScenarioIds.has(id)
      || (this.host.savingScenario && this.host.editingScenarioId === id);
  }

  saveScenario(): void {
    if (this.host.savingScenario || (this.host.editingScenarioId !== null && this.isScenarioBusy(this.host.editingScenarioId))) {
      return;
    }
    const trimmed = this.host.scenarioName.trim();
    if (!trimmed) {
      this.host.notifications.error('simulators.scenarios.nameRequired');
      return;
    }
    this.host.savingScenario = true;
    this.host.cdr.markForCheck();
    const request = {
      name: trimmed,
      description: this.host.scenarioDescription.trim() || null,
      taxYear: this.host.input.taxYear,
      favorite: this.host.editingScenarioId ? this.host.editingScenarioFavorite : false,
      input: this.host.input,
      version: this.host.editingScenarioVersion
    };
    const obs$ = this.host.editingScenarioId
      ? this.host.api.updateScenario(this.host.editingScenarioId, request)
      : this.host.api.createScenario(request);
    obs$.pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: saved => {
        this.host.savingScenario = false;
        this.host.editingScenarioId = saved.id;
        this.host.editingScenarioVersion = saved.version;
        this.host.editingScenarioFavorite = Boolean(saved.favorite);
        this.host.notifications.success('simulators.scenarios.saved');
        this.loadScenarios();
      },
      error: (err: HttpErrorResponse) => {
        this.host.savingScenario = false;
        if (err?.status === 409) {
          this.host.notifications.error('errors.recordChangedMeanwhile');
          this.loadScenarios();
        } else {
          this.host.notifications.error('simulators.scenarios.saveError');
        }
        this.host.cdr.markForCheck();
      }
    });
  }

  loadScenarioIntoEditor(scenario: SimulationScenario): void {
    this.host.input = structuredClone(scenario.input);
    this.host.scenarioName = scenario.name;
    this.host.scenarioDescription = scenario.description ?? '';
    this.host.editingScenarioId = scenario.id;
    this.host.editingScenarioVersion = scenario.version;
    this.host.editingScenarioFavorite = Boolean(scenario.favorite);
    this.host.notifications.success('simulators.scenarios.loaded');
    this.host.runCompare();
    this.host.runLab();
    this.host.cdr.markForCheck();
  }

  toggleFavorite(scenario: SimulationScenario): void {
    if (this.isScenarioBusy(scenario.id)) {
      return;
    }
    this.togglingFavoriteIds.add(scenario.id);
    this.host.cdr.markForCheck();
    this.host.api.updateScenario(scenario.id, {
      name: scenario.name,
      description: scenario.description,
      taxYear: scenario.taxYear,
      favorite: !scenario.favorite,
      input: scenario.input,
      version: scenario.version
    }).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: saved => {
        this.togglingFavoriteIds.delete(scenario.id);
        if (this.host.editingScenarioId === scenario.id) {
          this.host.editingScenarioFavorite = Boolean(saved?.favorite ?? !scenario.favorite);
          if (saved?.version !== undefined) {
            this.host.editingScenarioVersion = saved.version;
          }
        }
        this.host.cdr.markForCheck();
        this.loadScenarios();
      },
      error: (err: HttpErrorResponse) => {
        this.togglingFavoriteIds.delete(scenario.id);
        if (err?.status === 409) {
          this.host.notifications.error('errors.recordChangedMeanwhile');
          this.loadScenarios();
        } else {
          this.host.notifications.error('simulators.scenarios.saveError');
        }
        this.host.cdr.markForCheck();
      }
    });
  }

  deleteScenario(scenario: SimulationScenario): void {
    if (this.isScenarioBusy(scenario.id)) {
      return;
    }
    this.host.confirm.confirm({
      messageKey: 'simulators.scenarios.deleteConfirm',
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.isScenarioBusy(scenario.id)) {
        return;
      }
      this.deletingScenarioIds.add(scenario.id);
      this.host.cdr.markForCheck();
      this.host.api.deleteScenario(scenario.id).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
        next: () => {
          this.deletingScenarioIds.delete(scenario.id);
          if (this.host.editingScenarioId === scenario.id) {
            this.host.editingScenarioId = null;
            this.host.editingScenarioVersion = undefined;
            this.host.editingScenarioFavorite = false;
          }
          this.host.selectedDiffIds = this.host.selectedDiffIds.filter(id => id !== scenario.id);
          this.host.scenarios = this.host.scenarios.filter(s => s.id !== scenario.id);
          this.refreshDiff();
          this.host.notifications.success('simulators.scenarios.deleted');
          this.host.cdr.markForCheck();
          this.loadScenarios();
        },
        error: () => {
          this.deletingScenarioIds.delete(scenario.id);
          this.host.notifications.error('simulators.scenarios.deleteError');
          this.host.cdr.markForCheck();
        }
      });
    });
  }

  toggleDiffSelection(id: number): void {
    if (this.host.selectedDiffIds.includes(id)) {
      this.host.selectedDiffIds = this.host.selectedDiffIds.filter(v => v !== id);
    } else if (this.host.selectedDiffIds.length < 4) {
      this.host.selectedDiffIds = [...this.host.selectedDiffIds, id];
    }
    this.refreshDiff();
  }

  exportScenarioPdf(scenario: SimulationScenario): void {
    if (this.host.exportingId !== null) {
      return;
    }
    this.host.exportingId = scenario.id;
    const lang = this.host.translate.getCurrentLang() === 'en' ? 'EN' : 'FR';
    this.host.cdr.markForCheck();
    this.host.api.exportPdf(scenario.id, lang).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: blob => {
        this.host.exportingId = null;
        saveBlob(blob, `indezy-simulation-${scenario.id}.pdf`);
        this.host.cdr.markForCheck();
      },
      error: () => {
        this.host.exportingId = null;
        this.host.notifications.error('simulators.scenarios.exportError');
        this.host.cdr.markForCheck();
      }
    });
  }

  exportScenarioCsv(scenario: SimulationScenario): void {
    if (this.host.exportingId !== null) {
      return;
    }
    this.host.exportingId = scenario.id;
    this.host.cdr.markForCheck();
    this.host.api.exportCsv(scenario.id).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: blob => {
        this.host.exportingId = null;
        saveBlob(blob, `indezy-simulation-${scenario.id}.csv`);
        this.host.cdr.markForCheck();
      },
      error: () => {
        this.host.exportingId = null;
        this.host.notifications.error('simulators.scenarios.exportError');
        this.host.cdr.markForCheck();
      }
    });
  }

  runAiReview(scenario: SimulationScenario): void {
    if (this.host.aiLoadingId !== null) {
      return;
    }
    this.host.aiLoadingId = scenario.id;
    this.host.aiReview = null;
    this.host.aiReviewScenarioName = scenario.name;
    this.host.cdr.markForCheck();
    this.aiReviewSub?.unsubscribe();
    this.aiReviewSub = this.host.api.aiReview(scenario.id).pipe(takeUntilDestroyed(this.host.destroyRef)).subscribe({
      next: review => {
        this.host.aiReview = review;
        this.host.aiLoadingId = null;
        this.host.cdr.markForCheck();
      },
      error: () => {
        this.host.aiLoadingId = null;
        this.host.notifications.error('simulators.scenarios.aiError');
        this.host.cdr.markForCheck();
      }
    });
  }

  private refreshDiff(): void {
    this.diffSub?.unsubscribe();
    const chosen = this.host.scenarios.filter(s => this.host.selectedDiffIds.includes(s.id));
    if (chosen.length < 2) {
      this.host.diffResults = [];
      this.host.cdr.markForCheck();
      return;
    }
    this.diffSub = forkJoin(chosen.map(s => this.host.api.simulate(s.input)))
      .pipe(takeUntilDestroyed(this.host.destroyRef))
      .subscribe({
        next: results => {
          this.host.diffResults = chosen.map((scenario, idx) => ({ scenario, result: results[idx] }));
          this.host.cdr.markForCheck();
        },
        error: () => {
          this.host.diffResults = [];
          this.host.notifications.error('simulators.computeError');
          this.host.cdr.markForCheck();
        }
      });
  }
}
