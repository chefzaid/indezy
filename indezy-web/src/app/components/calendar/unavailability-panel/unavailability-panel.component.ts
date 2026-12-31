import { ChangeDetectionStrategy, Component, DestroyRef, EventEmitter, OnInit, Output, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { MatCardModule } from '@angular/material/card';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { TranslateModule } from '@ngx-translate/core';
import { UnavailabilityService } from '../../../services/unavailability/unavailability.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { UNAVAILABILITY_KINDS, UnavailabilityKind, UnavailabilityPeriod } from '../../../models/unavailability.models';

@Component({
  selector: 'app-unavailability-panel',
  standalone: true,
  imports: [
    CommonModule, FormsModule, MatCardModule, MatButtonModule, MatIconModule,
    MatFormFieldModule, MatInputModule, MatSelectModule, MatCheckboxModule, TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-card class="unavailability-card" data-unavailability-panel>
      <mat-card-header>
        <mat-card-title>
          <mat-icon>beach_access</mat-icon>
          {{ 'unavailability.title' | translate }}
        </mat-card-title>
        <mat-card-subtitle>{{ 'unavailability.subtitle' | translate }}</mat-card-subtitle>
      </mat-card-header>
      <mat-card-content>
        <form class="add-row" (ngSubmit)="add()">
          <mat-form-field appearance="outline" subscriptSizing="dynamic">
            <mat-label>{{ 'unavailability.startDate' | translate }}</mat-label>
            <input matInput type="date" [(ngModel)]="startDate" name="startDate" required>
          </mat-form-field>
          <mat-form-field appearance="outline" subscriptSizing="dynamic">
            <mat-label>{{ 'unavailability.endDate' | translate }}</mat-label>
            <input matInput type="date" [(ngModel)]="endDate" name="endDate" required>
          </mat-form-field>
          <mat-form-field appearance="outline" subscriptSizing="dynamic">
            <mat-label>{{ 'unavailability.kind' | translate }}</mat-label>
            <mat-select [(ngModel)]="kind" name="kind">
              @for (k of kinds; track k) {
                <mat-option [value]="k">{{ 'unavailability.kinds.' + k | translate }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="grow">
            <mat-label>{{ 'unavailability.label' | translate }}</mat-label>
            <input matInput maxlength="160" [(ngModel)]="label" name="label">
          </mat-form-field>
          <mat-checkbox [(ngModel)]="blockBooking" name="blockBooking">{{ 'unavailability.blockBooking' | translate }}</mat-checkbox>
          <mat-checkbox [(ngModel)]="prefillCra" name="prefillCra">{{ 'unavailability.prefillCra' | translate }}</mat-checkbox>
          <button mat-flat-button color="primary" type="submit" [disabled]="!startDate || !endDate || endDate < startDate || saving()" data-add-unavailability>
            {{ 'unavailability.add' | translate }}
          </button>
        </form>

        @if (periods().length > 0) {
          <ul class="periods-list">
            @for (p of periods(); track p.id) {
              <li>
                <span>
                  <strong>{{ p.startDate }} → {{ p.endDate }}</strong>
                  · {{ 'unavailability.kinds.' + p.kind | translate }}
                  @if (p.label) { — {{ p.label }} }
                  ({{ p.workingDays }} {{ 'unavailability.workingDays' | translate }})
                </span>
                <button mat-icon-button type="button" [disabled]="deletingIds().has(p.id)" (click)="remove(p.id)" [attr.aria-label]="'common.delete' | translate">
                  <mat-icon>delete_outline</mat-icon>
                </button>
              </li>
            }
          </ul>
        }
      </mat-card-content>
    </mat-card>
  `,
  styles: [`
    .unavailability-card { margin-top: 16px; }
    .add-row { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; }
    .grow { flex: 1 1 180px; }
    .periods-list { list-style: none; padding: 0; margin: 12px 0 0; display: flex; flex-direction: column; gap: 6px; }
    .periods-list li { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 6px 0; border-top: 1px solid var(--app-border); }
  `]
})
export class UnavailabilityPanelComponent implements OnInit {
  @Output() readonly changed = new EventEmitter<void>();

  private readonly service = inject(UnavailabilityService, { optional: true });
  private readonly notifications = inject(NotificationService, { optional: true });
  private readonly confirm = inject(ConfirmDialogService);
  private readonly destroyRef = inject(DestroyRef);
  readonly deletingIds = signal<ReadonlySet<number>>(new Set());

  readonly kinds = UNAVAILABILITY_KINDS;
  readonly periods = signal<UnavailabilityPeriod[]>([]);
  readonly saving = signal(false);

  startDate = '';
  endDate = '';
  kind: UnavailabilityKind = 'VACATION';
  label = '';
  blockBooking = true;
  prefillCra = true;

  ngOnInit(): void {
    this.service?.list().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (list) => this.periods.set(Array.isArray(list) ? list : []),
      error: () => undefined
    });
  }

  add(): void {
    if (this.saving() || !this.startDate || !this.endDate || this.endDate < this.startDate || !this.service) { return; }
    this.saving.set(true);
    this.service.create({
      startDate: this.startDate,
      endDate: this.endDate,
      kind: this.kind,
      label: this.label.trim() || null,
      blockBooking: this.blockBooking,
      prefillCraAbsence: this.prefillCra
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (created) => {
        this.periods.update(list => [...list, created]);
        this.startDate = '';
        this.endDate = '';
        this.label = '';
        this.saving.set(false);
        this.changed.emit();
      },
      error: () => {
        this.saving.set(false);
        this.notifications?.error('errors.saveFailed');
      }
    });
  }

  remove(id: number): void {
    if (this.deletingIds().has(id)) { return; }
    this.confirm.confirm({
      messageKey: 'unavailability.deleteConfirm',
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.deletingIds().has(id)) { return; }
      this.deletingIds.update(set => new Set([...set, id]));
      this.service?.delete(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.deletingIds.update(set => {
            const next = new Set(set);
            next.delete(id);
            return next;
          });
          this.periods.update(list => list.filter(p => p.id !== id));
          this.changed.emit();
        },
        error: () => {
          this.deletingIds.update(set => {
            const next = new Set(set);
            next.delete(id);
            return next;
          });
          this.notifications?.error('errors.deleteFailed');
        }
      });
    });
  }
}
