import { Component, ChangeDetectionStrategy } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { TranslateModule } from '@ngx-translate/core';

/** The longest content pasted, as the server takes it: room for a thousand contacts. */
export const CONTACT_IMPORT_MAX = 1000000;

/**
 * Collects a raw CSV or vCard payload to import contacts. Resolves with the pasted
 * content when confirmed, or {@code undefined} when cancelled.
 */
@Component({
  selector: 'app-contact-import-dialog',
  imports: [FormsModule, MatDialogModule, MatButtonModule, MatFormFieldModule, MatInputModule, TranslateModule],
  templateUrl: './contact-import-dialog.component.html',
  changeDetection: ChangeDetectionStrategy.Eager,
  styleUrls: ['./contact-import-dialog.component.scss']
})
export class ContactImportDialogComponent {
  content = '';
  readonly contentMax = CONTACT_IMPORT_MAX;

  constructor(private readonly dialogRef: MatDialogRef<ContactImportDialogComponent, string>) {}

  onImport(): void {
    if (this.content.trim()) {
      this.dialogRef.close(this.content);
    }
  }

  onCancel(): void {
    this.dialogRef.close();
  }
}
