import { Component, Inject, OnInit, ChangeDetectionStrategy } from '@angular/core';

import { FormBuilder, FormGroup, Validators, ReactiveFormsModule } from '@angular/forms';
import { MatDialogModule, MatDialogRef, MAT_DIALOG_DATA } from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule } from '@ngx-translate/core';

import { ProjectService } from '../../services/project/project.service';
import { ClientService } from '../../services/client/client.service';
import { NotificationService } from '../../services/notification/notification.service';
import { ClientDto } from '../../models/client.models';
import { CreateProjectDto, DAILY_RATE_MAX, ProjectStatus } from '../../models/project.models';
import { askBeforeClosing } from '../../shared/guards/ask-before-closing';
import { trimmed } from '../../shared/utils/trimmed-email';

const INTEGER_PATTERN = /^[0-9]+$/;

export interface KanbanQuickAddDialogData {
  status: ProjectStatus;
  statusLabel: string;
  freelanceId: number;
  /** Season shown on the board; the new card joins it (otherwise the running season). */
  seasonId?: number | null;
}

@Component({
  selector: 'app-kanban-quick-add-dialog',
  imports: [
    ReactiveFormsModule,
    MatDialogModule,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    MatIconModule,
    TranslateModule
],
  templateUrl: './kanban-quick-add-dialog.component.html',
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['./kanban-quick-add-dialog.component.scss']
})
export class KanbanQuickAddDialogComponent implements OnInit {
  readonly rateMax = DAILY_RATE_MAX;
  quickAddForm: FormGroup;
  clients: ClientDto[] = [];
  intermediaries: ClientDto[] = [];
  isSubmitting = false;

  constructor(
    private readonly fb: FormBuilder,
    private readonly dialogRef: MatDialogRef<KanbanQuickAddDialogComponent>,
    @Inject(MAT_DIALOG_DATA) public data: KanbanQuickAddDialogData,
    private readonly projectService: ProjectService,
    private readonly clientService: ClientService,
    private readonly notificationService: NotificationService
  ) {
    this.quickAddForm = this.fb.group({
      // As long as the server takes an opportunity's role.
      role: ['', [trimmed(Validators.required), trimmed(Validators.minLength(2)), Validators.maxLength(255)]],
      clientId: ['', Validators.required],
      middlemanId: [null as number | null],
      pricingKind: ['REGIE'],
      dailyRate: ['', [Validators.required, Validators.min(1), Validators.max(DAILY_RATE_MAX), Validators.pattern(INTEGER_PATTERN)]],
      fixedBudget: ['', [Validators.min(1), Validators.max(10_000_000), Validators.pattern(INTEGER_PATTERN)]]
    });
    this.quickAddForm.get('pricingKind')?.valueChanges.subscribe((kind: 'REGIE' | 'FORFAIT') => this.followPricingKind(kind));
    // A click beside the window or Escape asks before losing what was typed.
    askBeforeClosing(this.dialogRef, () => this.quickAddForm.dirty);
  }

  get isForfait(): boolean {
    return this.quickAddForm.get('pricingKind')?.value === 'FORFAIT';
  }

  private followPricingKind(kind: 'REGIE' | 'FORFAIT'): void {
    const dailyRate = this.quickAddForm.get('dailyRate');
    const fixedBudget = this.quickAddForm.get('fixedBudget');
    if (kind === 'FORFAIT') {
      dailyRate?.setValidators([Validators.min(0), Validators.max(DAILY_RATE_MAX), Validators.pattern(INTEGER_PATTERN)]);
      fixedBudget?.setValidators([Validators.required, Validators.min(1), Validators.max(10_000_000), Validators.pattern(INTEGER_PATTERN)]);
    } else {
      dailyRate?.setValidators([Validators.required, Validators.min(1), Validators.max(DAILY_RATE_MAX), Validators.pattern(INTEGER_PATTERN)]);
      fixedBudget?.setValidators([Validators.min(1), Validators.max(10_000_000), Validators.pattern(INTEGER_PATTERN)]);
      fixedBudget?.setValue('', { emitEvent: false });
    }
    dailyRate?.updateValueAndValidity({ emitEvent: false });
    fixedBudget?.updateValueAndValidity({ emitEvent: false });
  }

  ngOnInit(): void {
    this.clientService.getForCurrentFreelance().subscribe({
      next: (clients) => {
        const byName = (a: ClientDto, b: ClientDto): number => a.companyName.localeCompare(b.companyName);
        this.clients = clients.filter(client => client.isFinal !== false).sort(byName);
        this.intermediaries = clients.filter(client => client.isFinal === false).sort(byName);
      },
      error: () => this.notificationService.error('errors.loadingClients')
    });
  }

  onSubmit(): void {
    if (this.quickAddForm.valid && !this.isSubmitting) {
      this.isSubmitting = true;
      const formValue = this.quickAddForm.value;
      const isForfait = formValue.pricingKind === 'FORFAIT';
      const projectData: CreateProjectDto = {
        role: String(formValue.role ?? '').trim(),
        pricingKind: isForfait ? 'FORFAIT' : 'REGIE',
        dailyRate: isForfait ? 0 : Number(formValue.dailyRate),
        fixedBudget: isForfait ? Number(formValue.fixedBudget) : undefined,
        clientId: formValue.clientId,
        ...(formValue.middlemanId ? { middlemanId: formValue.middlemanId } : {}),
        status: this.data.status,
        freelanceId: this.data.freelanceId,
        ...(this.data.seasonId ? { seasonId: this.data.seasonId } : {})
      };

      this.projectService.create(projectData).subscribe({
        next: () => {
          this.notificationService.success('kanban.quickAddSuccess');
          this.dialogRef.close(true);
        },
        error: () => {
          this.notificationService.error('kanban.quickAddError');
          this.isSubmitting = false;
        }
      });
    }
  }

  onCancel(): void {
    this.dialogRef.close();
  }
}
