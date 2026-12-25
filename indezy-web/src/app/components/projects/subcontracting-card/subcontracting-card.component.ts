import { DecimalPipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, Input, OnChanges, SimpleChanges, inject, signal } from '@angular/core';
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
          <button mat-raised-button color="primary" type="button" [disabled]="!partnerName().trim()"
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
                        @if (p.dailyCostHt) { · {{ p.dailyCostHt | number:'1.0-0' }} € HT/j }
                        · {{ p.totalDays | number:'1.0-1' }} j ({{ p.totalCostHt | number:'1.0-0' }} € HT)
                      </span>
                    </div>
                    <button mat-icon-button type="button" (click)="removePartner(p)" [attr.aria-label]="'common.delete' | translate">
                      <mat-icon>delete_outline</mat-icon>
                    </button>
                  </div>

                  <div class="sub-entry-form">
                    <mat-form-field appearance="outline">
                      <mat-label>{{ 'subcontracting.month' | translate }}</mat-label>
                      <input matInput type="month" [ngModel]="entryMonth()" (ngModelChange)="entryMonth.set($event)">
                    </mat-form-field>
                    <mat-form-field appearance="outline">
                      <mat-label>{{ 'subcontracting.days' | translate }}</mat-label>
                      <input matInput type="number" min="0.5" step="0.5" [ngModel]="entryDays()" (ngModelChange)="entryDays.set($event)">
                    </mat-form-field>
                    <mat-checkbox [ngModel]="linkExpense()" (ngModelChange)="linkExpense.set($event)">
                      {{ 'subcontracting.linkExpense' | translate }}
                    </mat-checkbox>
                    <button mat-stroked-button color="primary" type="button" [disabled]="!entryMonth() || !entryDays()"
                      (click)="addEntry(p)" data-sub-add-entry>
                      <mat-icon>add</mat-icon>{{ 'subcontracting.logCost' | translate }}
                    </button>
                  </div>

                  @if ((p.entries ?? []).length > 0) {
                    <ul class="sub-entries">
                      @for (e of (p.entries ?? []); track e.id) {
                        <li>
                          <span>{{ e.month }} · {{ e.days ?? '—' }} j · <strong>{{ e.costHt | number:'1.2-2' }} € HT</strong>
                            @if (e.expenseId) { · <em>FEES</em> }</span>
                          <button mat-icon-button type="button" (click)="removeEntry(p, e.id)" [attr.aria-label]="'common.delete' | translate">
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

  readonly summary = signal<SubcontractingSummary | null>(null);
  readonly partnerName = signal('');
  readonly partnerRole = signal('');
  readonly dailyCost = signal<number | null>(null);
  readonly entryMonth = signal(new Date().toISOString().slice(0, 7));
  readonly entryDays = signal<number | null>(5);
  readonly linkExpense = signal(true);

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['projectId'] && this.projectId) {
      this.load();
    }
  }

  load(): void {
    this.service.summary(this.projectId).subscribe({
      next: s => this.summary.set(s && Array.isArray(s.subcontractors) ? s : null),
      error: () => undefined
    });
  }

  addPartner(): void {
    const name = this.partnerName().trim();
    if (!name) { return; }
    this.service.create(this.projectId, {
      partnerName: name, role: this.partnerRole().trim() || null, dailyCostHt: this.dailyCost()
    }).subscribe({
      next: () => {
        this.partnerName.set('');
        this.partnerRole.set('');
        this.dailyCost.set(null);
        this.notifications.success('subcontracting.partnerAdded');
        this.load();
      },
      error: () => this.notifications.error('subcontracting.saveError')
    });
  }

  removePartner(p: ProjectSubcontractor): void {
    this.service.delete(this.projectId, p.id).subscribe({ next: () => this.load(), error: () => undefined });
  }

  addEntry(p: ProjectSubcontractor): void {
    const m = this.entryMonth();
    const d = this.entryDays();
    if (!m || !d) { return; }
    this.service.addEntry(this.projectId, p.id, { month: m, days: d, linkToExpense: this.linkExpense() }).subscribe({
      next: () => {
        this.notifications.success('subcontracting.entryAdded');
        this.load();
      },
      error: () => this.notifications.error('subcontracting.saveError')
    });
  }

  removeEntry(p: ProjectSubcontractor, entryId: number): void {
    this.service.deleteEntry(this.projectId, p.id, entryId).subscribe({ next: () => this.load(), error: () => undefined });
  }
}
