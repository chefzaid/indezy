import { ChangeDetectionStrategy, Component, EventEmitter, Input, Output } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslateModule } from '@ngx-translate/core';

/**
 * Reversion / net-take-home calculator bar shown above the opportunity list so freelancers can tune
 * their effective net reversion rate and income tax rate and save them to their profile.
 */
@Component({
  selector: 'app-project-net-calculator-bar',
  imports: [MatButtonModule, MatCardModule, MatFormFieldModule, MatIconModule, MatInputModule, MatTooltipModule, TranslateModule],
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['../project-list.component.scss'],
  template: `
    <mat-card class="reversion-card">
      <mat-card-content>
        <div class="reversion-header">
          <mat-icon>account_balance</mat-icon>
          <span class="reversion-title">{{ 'projects.reversion.title' | translate }}</span>
        </div>
        <div class="reversion-controls">
          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="reversion-field">
            <mat-label>{{ 'projects.reversion.rate' | translate }}</mat-label>
            <input aria-label="{{ 'projects.reversion.rate' | translate }}" matInput type="number" [value]="reversionRate" min="0" max="100" step="0.5"
              (change)="reversionRateChange.emit($any($event.target).valueAsNumber)">
            <span matTextSuffix>%</span>
          </mat-form-field>
          <mat-form-field appearance="outline" subscriptSizing="dynamic" class="reversion-field">
            <mat-label>{{ 'projects.reversion.incomeTax' | translate }}</mat-label>
            <input aria-label="{{ 'projects.reversion.incomeTax' | translate }}" matInput type="number" [value]="incomeTaxRate" min="0" max="50" step="0.5"
              (change)="incomeTaxRateChange.emit($any($event.target).valueAsNumber)">
            <span matTextSuffix>%</span>
          </mat-form-field>
          <button mat-icon-button type="button" color="primary" (click)="save.emit()" [disabled]="saving"
            [matTooltip]="'projects.reversion.saveTooltip' | translate" [attr.aria-label]="'projects.reversion.saveTooltip' | translate">
            <mat-icon>save</mat-icon>
          </button>
          @if (dirty) {
            <span class="reversion-unsaved" data-reversion-dirty>{{ 'projects.reversion.unsaved' | translate }}</span>
          }
        </div>
        <div class="reversion-info">
          {{ 'projects.reversion.formula' | translate:{ rate: reversionRate, charges: socialChargesRate } }}
          @if (knownChargesRate) {
            <span data-reversion-known-charges>{{ 'projects.reversion.knownCharges' | translate }}</span>
          }
        </div>
      </mat-card-content>
    </mat-card>
  `
})
export class ProjectNetCalculatorBarComponent {
  @Input() reversionRate = 55;
  @Input() incomeTaxRate = 15;
  @Input() socialChargesRate = 45;
  @Input() knownChargesRate = false;
  @Input() dirty = false;
  @Input() saving = false;

  @Output() readonly reversionRateChange = new EventEmitter<number>();
  @Output() readonly incomeTaxRateChange = new EventEmitter<number>();
  @Output() readonly save = new EventEmitter<void>();
}
