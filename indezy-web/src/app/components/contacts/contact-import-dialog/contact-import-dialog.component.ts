import { Component, ChangeDetectionStrategy, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule } from '@ngx-translate/core';
import { askBeforeClosing } from '../../../shared/guards/ask-before-closing';

/** The longest content pasted, as the server takes it: room for a thousand contacts. */
export const CONTACT_IMPORT_MAX = 1000000;

export interface ContactImportDialogData {
  showCompanyOptions?: boolean;
}

export interface ContactImportDialogResult {
  content: string;
  newClientsFinal: boolean;
  defaultCity: string;
}

/**
 * Collects a raw CSV or vCard payload to import contacts. Resolves with the pasted
 * content (or structured options when {@code showCompanyOptions} is enabled) when confirmed,
 * or {@code undefined} when cancelled.
 */
@Component({
  selector: 'app-contact-import-dialog',
  imports: [FormsModule, MatDialogModule, MatButtonModule, MatFormFieldModule, MatInputModule, MatSelectModule, TranslateModule],
  templateUrl: './contact-import-dialog.component.html',
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['./contact-import-dialog.component.scss']
})
export class ContactImportDialogComponent {
  private readonly data = inject<ContactImportDialogData | null>(MAT_DIALOG_DATA, { optional: true });
  content = '';
  newClientsFinal = true;
  defaultCity = 'France';
  readonly showCompanyOptions = !!this.data?.showCompanyOptions;
  readonly contentMax = CONTACT_IMPORT_MAX;

  constructor(private readonly dialogRef: MatDialogRef<ContactImportDialogComponent, string | ContactImportDialogResult>) {
    askBeforeClosing(this.dialogRef, () => this.content.trim().length > 0);
  }

  onImport(): void {
    if (!this.content.trim()) {
      return;
    }
    if (this.showCompanyOptions) {
      this.dialogRef.close({
        content: this.content,
        newClientsFinal: this.newClientsFinal,
        defaultCity: this.defaultCity.trim() || 'France'
      });
    } else {
      this.dialogRef.close(this.content);
    }
  }

  onCancel(): void {
    this.dialogRef.close();
  }
}
