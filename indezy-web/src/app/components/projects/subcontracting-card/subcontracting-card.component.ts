import { DecimalPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, DestroyRef, Input, OnChanges, SimpleChanges, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { TranslateModule } from '@ngx-translate/core';
import { ProjectSubcontractor, SubcontractingSummary } from '../../../models';
import { SubcontractingService } from '../../../services/subcontracting/subcontracting.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';

@Component({
  selector: 'app-subcontracting-card',
  standalone: true,
  imports: [
    DecimalPipe, FormsModule, MatButtonModule, MatCardModule, MatCheckboxModule,
    MatFormFieldModule, MatIconModule, MatInputModule, TranslateModule
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <mat-card class="info-card subcontracting-card" data-subcontracting-card>
      <mat-card-header>
        <mat-card-title>
          <mat-icon aria-hidden="true">handshake</mat-icon>
          {{ 'subcontracting.title' | translate }}
        </mat-card-title>
        @if (summary(); as s) {
          @if (s.totalSubcontractedCostHt > 0) {
            <span class="sub-margin-pill" data-sub-margin-pill>
              {{ 'subcontracting.netMargin' | translate:{ amount: (s.netMarginHt | number:'1.0-0'), pct: (s.netMarginPct | number:'1.0-1') } }}
            </span>
          }
        }
      </mat-card-header>
      <mat-card-content>
        <div class="sub-form">
          <mat-form-field appearance="outline">
            <mat-label>{{ 'subcontracting.partnerName' | translate }}</mat-label>
            <input matInput autocomplete="organization" maxlength="160" [ngModel]="partnerName()"
              (ngModelChange)="partnerName.set($event)" data-sub-partner>
          </mat-form-field>
          <mat-form-field appearance="outline">
            <mat-label>{{ 'subcontracting.role' | translate }}</mat-label>
            <input matInput autocomplete="off" maxlength="160" [ngModel]="partnerRole()"
              (ngModelChange)="partnerRole.set($event)">
          </mat-form-field>
          <mat-form-field appearance="outline">
            <mat-label>{{ 'subcontracting.dailyCost' | translate }}</mat-label>
            <input matInput type="number" min="0" [ngModel]="dailyCost()" (ngModelChange)="dailyCost.set($event)">
            <span matTextSuffix>€</span>
          </mat-form-field>
          <button mat-raised-button color="primary" type="button" [disabled]="busy() || !partnerName().trim()"
            (click)="addPartner()" data-sub-add>
            <mat-icon>person_add</mat-icon>{{ 'subcontracting.addPartner' | translate }}
          </button>
        </div>

        @if (summary(); as s) {
          @if ((s.subcontractors ?? []).length === 0) {
            <p class="sub-empty">{{ 'subcontracting.empty' | translate }}</p>
          } @else {
            <ul class="sub-list">
              @for (p of (s.subcontractors ?? []); track p.id) {
                <li class="sub-item">
                  <div class="sub-head">
                    <div>
                      <strong>{{ p.partnerName }}</strong>
                      <span class="sub-meta">
                        {{ p.role || '' }}
                        @if (p.dailyCostHt) { · {{ 'subcontracting.dailyCostValue' | translate:{ amount: (p.dailyCostHt | number:'1.0-0') } }} }
                        · {{ p.totalDays | number:'1.0-1' }} {{ 'forfaitTracking.dayShort' | translate }} ({{ 'forfaitTracking.amountHt' | translate:{ amount: (p.totalCostHt | number:'1.0-0') } }})
                      </span>
                    </div>
                    <button mat-icon-button type="button" [disabled]="busy()" (click)="removePartner(p)" [attr.aria-label]="'common.delete' | translate">
                      <mat-icon>delete_outline</mat-icon>
                    </button>
                  </div>

                  <div class="sub-entry-form">
                    <mat-form-field appearance="outline">
                      <mat-label>{{ 'subcontracting.month' | translate }}</mat-label>
                      <input matInput type="month" [ngModel]="partnerDraft(p.id).month" (ngModelChange)="setPartnerDraft(p.id, 'month', $event)">
                    </mat-form-field>
                    <mat-form-field appearance="outline">
                      <mat-label>{{ 'subcontracting.days' | translate }}</mat-label>
                      <input matInput type="number" min="0.5" step="0.5" [ngModel]="partnerDraft(p.id).days" (ngModelChange)="setPartnerDraft(p.id, 'days', $event)">
                    </mat-form-field>
                    <mat-checkbox [ngModel]="partnerDraft(p.id).linkExpense" (ngModelChange)="setPartnerDraft(p.id, 'linkExpense', $event)">
                      {{ 'subcontracting.linkExpense' | translate }}
                    </mat-checkbox>
                    <button mat-stroked-button color="primary" type="button" [disabled]="busy() || !partnerDraft(p.id).month || !(partnerDraft(p.id).days && partnerDraft(p.id).days! > 0)"
                      (click)="addEntry(p)" data-sub-add-entry>
                      <mat-icon>add</mat-icon>{{ 'subcontracting.logCost' | translate }}
                    </button>
                  </div>

                  @if ((p.entries ?? []).length > 0) {
                    <ul class="sub-entries">
                      @for (e of (p.entries ?? []); track e.id) {
                        <li>
                          <span>{{ e.month }} · {{ e.days ?? '—' }} {{ 'forfaitTracking.dayShort' | translate }} · <strong>{{ 'forfaitTracking.amountHt' | translate:{ amount: (e.costHt | number:'1.2-2') } }}</strong>
                            @if (e.expenseId) { · <em>{{ 'expenses.categories.FEES' | translate }}</em> }</span>
                          <button mat-icon-button type="button" [disabled]="busy()" (click)="removeEntry(p, e.id)" [attr.aria-label]="'common.delete' | translate">
                            <mat-icon>close</mat-icon>
                          </button>
                        </li>
                      }
                    </ul>
                  }
                </li>
              }
            </ul>
          }
        }
      </mat-card-content>
    </mat-card>
  `,
  styles: `
    .sub-margin-pill { margin-left: auto; font-size: .8125rem; font-weight: 600; padding: 3px 10px;
      border-radius: 999px; background: var(--app-subtle); border: 1px solid var(--app-border); }
    .sub-form, .sub-entry-form { display: grid; grid-template-columns: repeat(auto-fit, minmax(130px, 1fr)); gap: 8px; align-items: center; margin-bottom: 10px; }
    .sub-list, .sub-entries { list-style: none; padding: 0; margin: 0; display: flex; flex-direction: column; gap: 8px; }
    .sub-item { border: 1px solid var(--app-border); border-radius: 8px; padding: 10px; }
    .sub-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px; }
    .sub-meta { display: block; font-size: .8125rem; color: var(--app-text-muted); }
    .sub-entries li { display: flex; justify-content: space-between; align-items: center; font-size: .8125rem; }
    .sub-empty { margin: 4px 0 0; font-size: .875rem; color: var(--app-text-muted); }
  `
})
export class SubcontractingCardComponent implements OnChanges {
  @Input({ required: true }) projectId!: number;

  private readonly service = inject(SubcontractingService);
  private readonly notifications = inject(NotificationService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub: Subscription | null = null;

  readonly busy = signal(false);
  readonly summary = signal<SubcontractingSummary | null>(null);
  readonly partnerName = signal('');
  readonly partnerRole = signal('');
  readonly dailyCost = signal<number | null>(null);
  readonly entryMonth = signal(SubcontractingCardComponent.localMonth());
  readonly entryDays = signal<number | null>(5);
  readonly linkExpense = signal(true);
  private readonly partnerDrafts = signal<Record<number, { month: string; days: number | null; linkExpense: boolean }>>({});

  partnerDraft(partnerId: number): { month: string; days: number | null; linkExpense: boolean } {
    return this.partnerDrafts()[partnerId] ?? {
      month: this.entryMonth(),
      days: this.entryDays(),
      linkExpense: this.linkExpense()
    };
  }

  setPartnerDraft<K extends 'month' | 'days' | 'linkExpense'>(
    partnerId: number,
    key: K,
    value: { month: string; days: number | null; linkExpense: boolean }[K]
  ): void {
    const current = this.partnerDraft(partnerId);
    this.partnerDrafts.update(map => ({ ...map, [partnerId]: { ...current, [key]: value } }));
  }

  private static localMonth(): string {
    const now = new Date();
    return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`;
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['projectId']) {
      this.summary.set(null);
      this.partnerDrafts.set({});
      this.loadSub?.unsubscribe();
      if (this.projectId) {
        this.load();
      }
    }
  }

  load(): void {
    const id = this.projectId;
    this.loadSub?.unsubscribe();
    this.loadSub = this.service.summary(id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: s => {
        if (this.projectId === id) {
          this.summary.set(s && Array.isArray(s.subcontractors) ? s : null);
        }
      },
      error: () => {
        if (this.projectId === id) {
          this.summary.set(null);
        }
      }
    });
  }

  addPartner(): void {
    const name = this.partnerName().trim();
    const cost = this.dailyCost();
    if (this.busy() || !name || (cost !== null && cost < 0)) { return; }
    this.busy.set(true);
    this.service.create(this.projectId, {
      partnerName: name, role: this.partnerRole().trim() || null, dailyCostHt: cost
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.busy.set(false);
        this.partnerName.set('');
        this.partnerRole.set('');
        this.dailyCost.set(null);
        this.notifications.success('subcontracting.partnerAdded');
        this.load();
      },
      error: () => {
        this.busy.set(false);
        this.notifications.error('subcontracting.saveError');
      }
    });
  }

  removePartner(p: ProjectSubcontractor): void {
    if (this.busy()) { return; }
    this.confirm.confirm({
      messageKey: 'subcontracting.deletePartnerConfirm',
      messageParams: { name: p.partnerName },
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.busy()) { return; }
      this.busy.set(true);
      this.service.delete(this.projectId, p.id).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.busy.set(false);
          this.load();
        },
        error: () => {
          this.busy.set(false);
          this.notifications.error('subcontracting.saveError');
        }
      });
    });
  }

  addEntry(p: ProjectSubcontractor): void {
    const draft = this.partnerDraft(p.id);
    if (this.busy() || !draft.month || !draft.days || draft.days <= 0) { return; }
    this.busy.set(true);
    this.service.addEntry(this.projectId, p.id, { month: draft.month, days: draft.days, linkToExpense: draft.linkExpense })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: () => {
          this.busy.set(false);
          this.notifications.success('subcontracting.entryAdded');
          this.load();
        },
        error: () => {
          this.busy.set(false);
          this.notifications.error('subcontracting.saveError');
        }
      });
  }

  removeEntry(p: ProjectSubcontractor, entryId: number): void {
    if (this.busy()) { return; }
    this.confirm.confirm({
      messageKey: 'subcontracting.deleteEntryConfirm',
      confirmKey: 'common.delete',
      danger: true
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe(confirmed => {
      if (!confirmed || this.busy()) { return; }
      this.busy.set(true);
      this.service.deleteEntry(this.projectId, p.id, entryId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
        next: () => {
          this.busy.set(false);
          this.load();
        },
        error: () => {
          this.busy.set(false);
          this.notifications.error('subcontracting.saveError');
        }
      });
    });
  }
}
