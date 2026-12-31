import { ChangeDetectionStrategy, Component, DestroyRef, Input, OnChanges, SimpleChanges, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatChipsModule } from '@angular/material/chips';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { TranslateModule } from '@ngx-translate/core';
import { MissionLogEntry, MissionLogSynthesis } from '../../../models';
import { MissionLogService } from '../../../services/mission-log/mission-log.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CopyService } from '../../../shared/services/copy.service';

@Component({
  selector: 'app-mission-log-card',
  standalone: true,
  imports: [
    FormsModule, MatButtonModule, MatCardModule, MatCheckboxModule, MatChipsModule,
    MatFormFieldModule, MatIconModule, MatInputModule, MatProgressSpinnerModule, TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-card class="info-card mission-log-card" data-mission-log-card>
      <mat-card-header>
        <mat-card-title>
          <mat-icon aria-hidden="true">menu_book</mat-icon>
          {{ 'missionLog.title' | translate }}
        </mat-card-title>
        <div class="ml-header-actions">
          @if (entries().length > 0) {
            <button mat-stroked-button color="primary" type="button" [disabled]="synthesizing()"
              (click)="synthesize()" data-ml-synthesize>
              <mat-icon>auto_awesome</mat-icon>
              {{ 'missionLog.synthesize' | translate }}
            </button>
          }
        </div>
      </mat-card-header>
      <mat-card-content>
        <p class="ml-hint">{{ 'missionLog.hint' | translate }}</p>

        <div class="ml-form">
          <div class="ml-row">
            <mat-form-field appearance="outline">
              <mat-label>{{ 'missionLog.weekStart' | translate }}</mat-label>
              <input matInput type="date" [ngModel]="weekStart()" (ngModelChange)="weekStart.set($event)" data-ml-week>
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>{{ 'missionLog.tags' | translate }}</mat-label>
              <input matInput autocomplete="off" maxlength="160" [ngModel]="tagsInput()"
                (ngModelChange)="tagsInput.set($event)" [placeholder]="'missionLog.tagsPlaceholder' | translate">
            </mat-form-field>
          </div>
          <mat-form-field appearance="outline" class="full-w">
            <mat-label>{{ 'missionLog.summary' | translate }}</mat-label>
            <textarea matInput rows="2" maxlength="2000" [ngModel]="summary()"
              (ngModelChange)="summary.set($event)" [placeholder]="'missionLog.summaryPlaceholder' | translate"
              data-ml-summary></textarea>
          </mat-form-field>
          <div class="ml-form-footer">
            <mat-checkbox [ngModel]="includeInCra()" (ngModelChange)="includeInCra.set($event)">
              {{ 'missionLog.includeInCra' | translate }}
            </mat-checkbox>
            <button mat-raised-button color="primary" type="button" [disabled]="saving() || !summary().trim() || !weekStart()"
              (click)="addEntry()" data-ml-add>
              <mat-icon>add</mat-icon>
              {{ 'missionLog.add' | translate }}
            </button>
          </div>
        </div>

        @if (synthesis(); as synth) {
          <section class="ml-synthesis" data-ml-synthesis-box>
            <div class="ml-synth-head">
              <h4>{{ 'missionLog.synthesisTitle' | translate }}</h4>
              <button mat-button type="button" (click)="copySynthesis(synth)" data-ml-copy>
                <mat-icon>content_copy</mat-icon>
                {{ 'missionLog.copyForCv' | translate }}
              </button>
            </div>
            <ul>
              @for (b of synth.bullets; track $index) {
                <li>{{ b }}</li>
              }
            </ul>
            @if (synth.renewalPitch) {
              <p class="ml-pitch">{{ synth.renewalPitch }}</p>
            }
          </section>
        }

        @if (loading()) {
          <div class="ml-loading"><mat-spinner diameter="28" [attr.aria-label]="'common.loading' | translate"></mat-spinner></div>
        } @else if (entries().length === 0) {
          <p class="ml-empty">{{ 'missionLog.empty' | translate }}</p>
        } @else {
          <ul class="ml-list">
            @for (e of entries(); track e.id) {
              <li class="ml-item">
                <div class="ml-item-head">
                  <strong>{{ e.weekStart }}</strong>
                  @if (e.includeInCra) {
                    <span class="ml-cra-pill">CRA</span>
                  }
                  <span class="ml-spacer"></span>
                  <button mat-icon-button type="button" [disabled]="deletingIds().has(e.id)" (click)="remove(e)"
                    [attr.aria-label]="'common.delete' | translate">
                    <mat-icon>delete_outline</mat-icon>
                  </button>
                </div>
                <p class="ml-item-summary">{{ e.summary }}</p>
                @if (e.impactTags.length > 0) {
                  <div class="ml-tags">
                    @for (t of e.impactTags; track t) {
                      <span class="ml-tag">{{ t }}</span>
                    }
                  </div>
                }
              </li>
            }
          </ul>
        }
      </mat-card-content>
    </mat-card>
  `,
  styles: `
    .ml-header-actions { margin-left: auto; }
    .ml-hint { margin: 0 0 12px; font-size: .875rem; color: var(--app-text-muted); }
    .ml-form { display: flex; flex-direction: column; gap: 8px; margin-bottom: 14px; }
    .ml-row { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 10px; }
    .full-w { width: 100%; }
    .ml-form-footer { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: 8px; }
    .ml-loading { display: flex; justify-content: center; padding: 12px; }
    .ml-empty { color: var(--app-text-muted); font-size: .875rem; margin: 8px 0 0; }
    .ml-list { list-style: none; padding: 0; margin: 0; display: flex; flex-direction: column; gap: 10px; }
    .ml-item { border: 1px solid var(--app-border); border-radius: 8px; padding: 10px 12px; }
    .ml-item-head { display: flex; align-items: center; gap: 8px; }
    .ml-spacer { flex: 1; }
    .ml-cra-pill { font-size: .75rem; padding: 1px 7px; border-radius: 999px; background: var(--app-subtle); border: 1px solid var(--app-border); }
    .ml-item-summary { margin: 4px 0 0; white-space: pre-wrap; overflow-wrap: anywhere; }
    .ml-tags { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 6px; }
    .ml-tag { font-size: .75rem; padding: 2px 8px; border-radius: 999px; background: var(--app-subtle); }
    .ml-synthesis { background: var(--app-subtle); border: 1px solid var(--app-border); border-radius: 10px; padding: 12px; margin-bottom: 14px; }
    .ml-synth-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
    .ml-synth-head h4 { margin: 0; font-size: .9375rem; }
    .ml-synthesis ul { margin: 8px 0; padding-left: 18px; }
    .ml-pitch { margin: 6px 0 0; font-style: italic; font-size: .875rem; }
  `
})
export class MissionLogCardComponent implements OnChanges {
  @Input({ required: true }) projectId!: number;

  private readonly service = inject(MissionLogService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly copier = inject(CopyService);
  readonly deletingIds = signal<ReadonlySet<number>>(new Set());

  readonly loading = signal(false);
  readonly saving = signal(false);
  readonly synthesizing = signal(false);
  readonly entries = signal<MissionLogEntry[]>([]);
  readonly synthesis = signal<MissionLogSynthesis | null>(null);

  private readonly destroyRef = inject(DestroyRef);
  private loadSub: Subscription | null = null;
  readonly weekStart = signal(MissionLogCardComponent.currentMondayIso());
  readonly summary = signal('');
  readonly tagsInput = signal('');
  readonly includeInCra = signal(true);

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['projectId']) {
      this.entries.set([]);
      this.synthesis.set(null);
      this.loadSub?.unsubscribe();
      if (this.projectId) {
        this.load();
      }
    }
  }

  load(): void {
    const id = this.projectId;
    this.loading.set(true);
    this.loadSub?.unsubscribe();
    this.loadSub = this.service.list(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: rows => {
        if (this.projectId === id) {
          this.entries.set(rows);
          this.loading.set(false);
        }
      },
      error: () => {
        if (this.projectId === id) {
          this.loading.set(false);
        }
      }
    });
  }

  addEntry(): void {
    const summaryText = this.summary().trim();
    if (this.saving() || !summaryText || !this.weekStart()) { return; }
    const tags = this.tagsInput().split(',').map(s => s.trim()).filter(Boolean);
    this.saving.set(true);
    this.service.create(this.projectId, {
      weekStart: this.weekStart(),
      summary: summaryText,
      impactTags: tags,
      includeInCra: this.includeInCra()
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: created => {
        this.entries.set([created, ...this.entries()]);
        this.summary.set('');
        this.tagsInput.set('');
        this.saving.set(false);
        this.notifications.success('missionLog.saved');
      },
      error: () => {
        this.saving.set(false);
        this.notifications.error('missionLog.saveError');
      }
    });
  }

  remove(entry: MissionLogEntry): void {
    if (this.deletingIds().has(entry.id)) { return; }
    this.confirm.confirm({
      messageKey: 'missionLog.deleteConfirm',
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.deletingIds().has(entry.id)) { return; }
      this.deletingIds.update(set => new Set([...set, entry.id]));
      this.service.delete(this.projectId, entry.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.deletingIds.update(set => {
            const next = new Set(set);
            next.delete(entry.id);
            return next;
          });
          this.entries.set(this.entries().filter(e => e.id !== entry.id));
        },
        error: () => {
          this.deletingIds.update(set => {
            const next = new Set(set);
            next.delete(entry.id);
            return next;
          });
          this.notifications.error('missionLog.deleteError');
        }
      });
    });
  }

  synthesize(): void {
    if (this.synthesizing()) { return; }
    const id = this.projectId;
    this.synthesizing.set(true);
    this.service.synthesize(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: res => {
        if (this.projectId === id) {
          this.synthesis.set(res);
        }
        this.synthesizing.set(false);
      },
      error: () => {
        this.synthesizing.set(false);
        this.notifications.error('missionLog.synthError');
      }
    });
  }

  copySynthesis(synth: MissionLogSynthesis): void {
    const text = synth.bullets.map(b => `• ${b}`).join('\n')
      + (synth.renewalPitch ? `\n\n${synth.renewalPitch}` : '');
    this.copier.copy(text, 'missionLog.copied', 'missionLog.copyFailed');
  }

  private static currentMondayIso(): string {
    const d = new Date();
    const diff = (d.getDay() + 6) % 7;
    d.setDate(d.getDate() - diff);
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  }
}
