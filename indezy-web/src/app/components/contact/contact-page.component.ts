import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, ElementRef, HostListener, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { CONTACT_ADDRESS, SUPPORT_KINDS, SupportKind } from '../../models';
import { AuthService } from '../../services/auth/auth.service';
import { SupportService } from '../../services/support/support.service';
import { PublicPageHeaderComponent } from '../../shared/components/public-page-header/public-page-header.component';
import { LeavesUnsaved, warnIfUnsaved } from '../../shared/guards/unsaved-changes.guard';
import { PublicSeoService } from '../../shared/services/public-seo.service';
import { currentLanguage, documentLanguage } from '../../shared/locale/app-locale';
import { trimmed, trimmedEmail } from '../../shared/utils/trimmed-email';

/** An address with a domain holding a dot, as the server asks: `name@example` is refused before sending. */
const ADDRESS = /^[^@\s]+@[^@\s.]+(\.[^@\s.]+)+$/;

/**
 * Contact (`/contact`, see docs/features.md#support-requests): a visitor without an account writes to the Indezy team,
 * answered by email; a member is pointed to Support, where the answer shows in the app.
 */
@Component({
  selector: 'app-contact-page',
  imports: [ReactiveFormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatIconModule, MatInputModule, MatProgressSpinnerModule, MatSelectModule, TranslateModule,
    PublicPageHeaderComponent],
  templateUrl: './contact-page.component.html',
  styleUrls: ['./contact-page.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class ContactPageComponent implements OnInit, LeavesUnsaved {
  readonly auth = inject(AuthService);
  private readonly support = inject(SupportService);
  private readonly translate = inject(TranslateService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly seo = inject(PublicSeoService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly destroyRef = inject(DestroyRef);

  ngOnInit(): void {
    if (!this.auth.isAuthenticated()) {
      this.seo.apply({
        title: `${this.translate.instant('contact.title')} – Indezy`,
        description: this.translate.instant('contact.intro'),
        canonicalPath: '/contact',
        language: currentLanguage(this.translate)
      });
    }
  }

  hasUnsavedChanges(): boolean {
    const { subject, description } = this.form.getRawValue();
    return !this.sending && !this.sentTo && (subject.trim().length > 0 || description.trim().length > 0);
  }

  @HostListener('window:beforeunload', ['$event'])
  warnBeforeUnload(event: BeforeUnloadEvent): void {
    warnIfUnsaved(this, event);
  }

  readonly address = CONTACT_ADDRESS;
  readonly kinds = SUPPORT_KINDS;
  readonly form = inject(FormBuilder).nonNullable.group({
    email: ['', [trimmed(Validators.required), trimmedEmail, trimmed(Validators.pattern(ADDRESS)), Validators.maxLength(254)]],
    kind: ['QUESTION' as SupportKind, Validators.required],
    subject: ['', [trimmed(Validators.required), Validators.maxLength(150)]],
    description: ['', [trimmed(Validators.required), Validators.maxLength(5000)]],
    // Hidden from people: only robots fill it in.
    website: ['']
  });
  sending = false;
  /** The address the message was sent from, once sent. */
  sentTo: string | null = null;
  /** The translation key of the last failure, shown under the form. */
  error: string | null = null;

  send(): void {
    if (this.form.invalid || this.sending) {
      this.form.markAllAsTouched();
      return;
    }
    const value = this.form.getRawValue();
    const email = value.email.trim();
    this.sending = true;
    this.error = null;
    this.support.contact({
      email, kind: value.kind, subject: value.subject.trim(), description: value.description.trim(),
      language: documentLanguage(this.translate), website: value.website || null
    }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => {
        this.sending = false;
        this.sentTo = email;
        this.form.reset({ email, kind: value.kind, subject: '', description: '', website: '' });
        this.changes.markForCheck();
        setTimeout(() => this.host.nativeElement.querySelector<HTMLElement>('[data-contact-sent]')?.focus());
      },
      error: (failure: HttpErrorResponse) => {
        this.sending = false;
        this.error = failure.status === 429 ? 'contact.tooMany' : 'contact.sendError';
        this.changes.markForCheck();
      }
    });
  }

  /** Back to an empty message, the address kept. */
  writeAgain(): void {
    this.sentTo = null;
    this.changes.markForCheck();
    setTimeout(() => this.host.nativeElement.querySelector<HTMLElement>('[data-contact-email]')?.focus());
  }
}
