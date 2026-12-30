import { Component, Inject, ChangeDetectionStrategy } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatDialogModule, MatDialogRef, MAT_DIALOG_DATA } from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule } from '@ngx-translate/core';
import { askBeforeClosing } from '../../../shared/guards/ask-before-closing';

export interface RenameTagDialogData {
  tags: string[];
}

/** The longest skill name, as the server takes it. */
export const RENAME_TAG_MAX = 60;

export interface RenameTagResult {
  from: string;
  to: string;
}

/**
 * Collects the tag to rename (from the current project's tags) and its new name.
 * Resolves with {@link RenameTagResult} when confirmed, or {@code undefined} when cancelled.
 */
@Component({
  selector: 'app-rename-tag-dialog',
  imports: [FormsModule, MatDialogModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatSelectModule, TranslateModule],
  templateUrl: './rename-tag-dialog.component.html',
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['./rename-tag-dialog.component.scss']
})
export class RenameTagDialogComponent {
  from = '';
  to = '';
  readonly max = RENAME_TAG_MAX;

  /** Whether the new name is two skills: a comma separates them. */
  get twoSkills(): boolean {
    return this.to.includes(',');
  }

  /** Whether the new name can be given: one skill, not blank. */
  get valid(): boolean {
    return !!this.from && !!this.to.trim() && !this.twoSkills && this.to.trim().length <= RENAME_TAG_MAX;
  }

  constructor(
    private readonly dialogRef: MatDialogRef<RenameTagDialogComponent, RenameTagResult>,
    @Inject(MAT_DIALOG_DATA) public data: RenameTagDialogData
  ) {
    this.from = data.tags[0] ?? '';
    askBeforeClosing(this.dialogRef, () => this.to.trim().length > 0);
  }

  onConfirm(): void {
    if (this.valid) {
      this.dialogRef.close({ from: this.from, to: this.to.trim() });
    }
  }

  onCancel(): void {
    this.dialogRef.close();
  }
}
