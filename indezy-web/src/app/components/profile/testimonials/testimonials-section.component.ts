import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, OnInit, ViewChild, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DatePipe } from '@angular/common';
import { FormBuilder, FormGroupDirective, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { Subscription, filter, switchMap } from 'rxjs';

import { ContactDto, Testimonial } from '../../../models';
import { ContactService } from '../../../services/contact/contact.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { TestimonialService } from '../../../services/testimonial/testimonial.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { mailtoLink } from '../../../shared/utils/email-template';
import { trimmed, trimmedEmail } from '../../../shared/utils/trimmed-email';

/** The choice of someone outside the contacts, who is then asked by their names and email. */
const EXTERNAL = 'EXTERNAL';

/** A testimonial's link, built from its token once: the page an author opens without an account, and where it was emailed. */
interface AskedLink {
  recipient: string;
  url: string;
  email: string | null;
  emailed: boolean;
}

/**
 * The public page's testimonials (see docs/features.md#testimonials): ask a contact through a link, then show a
 * written testimonial on the public profile or keep it hidden.
 */
@Component({
  selector: 'app-testimonials-section',
  imports: [DatePipe, ReactiveFormsModule, MatButtonModule, MatCardModule, MatFormFieldModule, MatIconModule, MatInputModule,
    MatSelectModule, TranslateModule],
  templateUrl: './testimonials-section.component.html',
  styleUrls: ['./testimonials-section.component.scss'],
  changeDetection: ChangeDetectionStrategy.Eager
})
export class TestimonialsSectionComponent implements OnInit {
  /** The form's directive, reset with it after a send so its emptied fields show no error. */
  @ViewChild('askForm') private askForm?: FormGroupDirective;

  private readonly testimonialService = inject(TestimonialService);
  private readonly contactService = inject(ContactService);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly translate = inject(TranslateService);
  private readonly notifications = inject(NotificationService);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly destroyRef = inject(DestroyRef);
  private loadSub?: Subscription;

  /** A contact, or an external person: their first and last names and the email their link goes to. */
  readonly form = inject(FormBuilder).nonNullable.group({
    contactId: [EXTERNAL as number | typeof EXTERNAL],
    firstName: ['', [Validators.required, Validators.maxLength(60)]],
    lastName: ['', [Validators.required, Validators.maxLength(60)]],
    // An address the link can reach: a domain with its extension, as the server asks.
    email: ['', [Validators.required, trimmedEmail, trimmed(Validators.pattern(/^[^@\s]+@[^@\s.]+(?:\.[^@\s.]+)+$/)), Validators.maxLength(254)]]
  });

  testimonials: Testimonial[] = [];
  contacts: ContactDto[] = [];
  asked: AskedLink | null = null;
  readonly EXTERNAL = EXTERNAL;
  asking = false;
  renewingId: number | null = null;

  ngOnInit(): void {
    this.load();
    this.contactService.getForCurrentFreelance().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: contacts => {
        this.contacts = contacts;
        this.changes.markForCheck();
      },
      error: () => this.contacts = []
    });
  }

  private load(): void {
    this.loadSub?.unsubscribe();
    this.loadSub = this.testimonialService.list().pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: testimonials => this.show(testimonials),
      error: () => this.notifications.error('profile.testimonials.loadError')
    });
  }

  isExpired(testimonial: Testimonial): boolean {
    return testimonial.status === 'REQUESTED' && new Date(testimonial.expiresAt).getTime() <= Date.now();
  }

  ask(): void {
    if (this.asking) {
      return;
    }
    const { contactId, firstName, lastName, email } = this.form.getRawValue();
    const external = { firstName: firstName.trim(), lastName: lastName.trim(), email: email.trim() };
    if (contactId === EXTERNAL) {
      this.form.patchValue(external);
      if (this.form.controls.firstName.invalid || this.form.controls.lastName.invalid || this.form.controls.email.invalid) {
        this.form.markAllAsTouched();
        return;
      }
    }
    this.asking = true;
    this.testimonialService.request(contactId !== EXTERNAL ? { contactId } : { recipientFirstName: external.firstName,
      recipientLastName: external.lastName, recipientEmail: external.email }).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: link => {
        this.asking = false;
        this.asked = { recipient: link.testimonial.recipientName, url: `${globalThis.location.origin}/testimonial#${link.token}`,
          email: link.testimonial.recipientEmail ?? null, emailed: link.emailed };
        this.resetAfterSubmit(this.askForm);
        this.show([link.testimonial, ...this.testimonials]);
      },
      error: (error: HttpErrorResponse) => {
        this.asking = false;
        this.notifications.error(error.status === 409 ? 'profile.testimonials.askLimit' : 'profile.testimonials.askError');
        this.changes.markForCheck();
      }
    });
  }

  copy(link: AskedLink): void {
    globalThis.navigator.clipboard.writeText(link.url).then(
      () => this.notifications.success('profile.testimonials.copied'),
      () => this.notifications.error('profile.testimonials.copyError'));
  }

  /** The request by email, to the person asked when their address was given, greeting them by name. */
  mailto(link: AskedLink): string {
    const params = { name: link.recipient, url: link.url };
    return mailtoLink(link.email, this.translate.instant('profile.testimonials.emailSubject'), this.translate.instant('profile.testimonials.emailBody', params));
  }

  readonly busyIds = new Set<number>();

  isBusy(id: number): boolean {
    return this.busyIds.has(id) || this.renewingId === id;
  }

  setStatus(testimonial: Testimonial, status: 'APPROVED' | 'HIDDEN'): void {
    if (this.isBusy(testimonial.id)) {
      return;
    }
    this.busyIds.add(testimonial.id);
    this.testimonialService.setStatus(testimonial.id, status, testimonial.version).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: saved => {
        this.busyIds.delete(testimonial.id);
        this.show(this.testimonials.map(each => each.id === saved.id ? saved : each));
      },
      error: (error: HttpErrorResponse) => {
        this.busyIds.delete(testimonial.id);
        if (error.status === 409) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
        } else {
          this.notifications.error('profile.testimonials.saveError');
        }
      }
    });
  }

  renew(testimonial: Testimonial): void {
    if (this.renewingId !== null || this.busyIds.has(testimonial.id)) {
      return;
    }
    this.renewingId = testimonial.id;
    this.changes.markForCheck();
    const req$ = testimonial.version !== undefined
      ? this.testimonialService.renew(testimonial.id, testimonial.version)
      : this.testimonialService.renew(testimonial.id);
    req$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: link => {
        this.renewingId = null;
        this.asked = { recipient: link.testimonial.recipientName, url: `${globalThis.location.origin}/testimonial#${link.token}`,
          email: link.testimonial.recipientEmail ?? null, emailed: link.emailed };
        this.show(this.testimonials.map(each => each.id === link.testimonial.id ? link.testimonial : each));
        this.notifications.success('profile.testimonials.renewed');
      },
      error: (error: HttpErrorResponse) => {
        this.renewingId = null;
        const msg = String(error.error?.message ?? '').toLowerCase();
        if (error.status === 409 && /meanwhile|concurrent|optimistic|version|changed|modifi|stale/.test(msg)) {
          this.notifications.error('errors.recordChangedMeanwhile');
          this.load();
        } else {
          this.notifications.error(error.status === 409 ? 'profile.testimonials.askLimit' : 'profile.testimonials.renewError');
        }
        this.changes.markForCheck();
      }
    });
  }

  remove(testimonial: Testimonial): void {
    if (this.isBusy(testimonial.id)) {
      return;
    }
    this.confirm.confirm({ titleKey: 'profile.testimonials.deleteTitle', messageKey: 'profile.testimonials.deleteMessage',
      messageParams: { name: testimonial.authorName ?? testimonial.recipientName }, confirmKey: 'common.delete', danger: true }).pipe(
      filter(confirmed => !!confirmed && !this.isBusy(testimonial.id)),
      switchMap(() => {
        this.busyIds.add(testimonial.id);
        return this.testimonialService.delete(testimonial.id);
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: () => {
        this.busyIds.delete(testimonial.id);
        this.show(this.testimonials.filter(each => each.id !== testimonial.id));
      },
      error: () => {
        this.busyIds.delete(testimonial.id);
        this.notifications.error('profile.testimonials.deleteError');
      }
    });
  }

  private show(testimonials: Testimonial[]): void {
    this.testimonials = testimonials;
    this.changes.markForCheck();
  }

  /** Empties the form after a send: its submitted state too, or its required fields show an error at once. */
  private resetAfterSubmit(directive: FormGroupDirective | undefined, value?: Parameters<typeof this.form.reset>[0]): void {
    if (directive) {
      directive.resetForm(value);
    } else {
      this.form.reset(value);
    }
  }
}
