import { DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, of } from 'rxjs';
import { AvailabilityRecipient, BookingPage, ContactEmailStatus, CvProfile, EmailTemplate, NetworkPost, ProspectionCampaign } from '../../../models';
import { UserProfile } from '../../../models/user-management.models';
import { BookingService } from '../../../services/booking/booking.service';
import { ContactService } from '../../../services/contact/contact.service';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { EmailTemplateService } from '../../../services/email-template/email-template.service';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { ConfirmDialogService } from '../../services/confirm-dialog.service';
import * as availPersonal from './availability-personalisation.helper';

export interface AvailabilityBootstrapServices {
  bookingService: BookingService | null;
  contacts: ContactService;
  network: NetworkService;
  profiles: CvProfileService;
  emailTemplateService: EmailTemplateService | null;
  userService: UserManagementService | null;
  destroyRef: DestroyRef;
}

export interface AvailabilityBootstrapCallbacks {
  onBookingPage: (page: BookingPage | null) => void;
  onEmailStatus: (status: ContactEmailStatus | null) => void;
  onMemberMissions: (posts: NetworkPost[]) => void;
  onRecipients: (recipients: AvailabilityRecipient[]) => void;
  onCvProfiles: (profiles: CvProfile[]) => void;
  onEmailTemplates: (templates: EmailTemplate[]) => void;
  onUserProfile: (profile: UserProfile | null) => void;
}

export function bootstrapAvailabilityData(
  services: AvailabilityBootstrapServices,
  memberMissionsLimit: number,
  callbacks: AvailabilityBootstrapCallbacks
): void {
  const { destroyRef } = services;
  services.bookingService?.page().pipe(catchError(() => of(null)), takeUntilDestroyed(destroyRef))
    .subscribe(page => callbacks.onBookingPage(page));
  services.contacts.emailStatus?.()?.pipe(catchError(() => of(null)), takeUntilDestroyed(destroyRef))
    .subscribe(status => callbacks.onEmailStatus(status));
  services.network.missions(0, { bestMatch: true, hideTaken: true }, true).pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: page => callbacks.onMemberMissions((page.posts ?? []).slice(0, memberMissionsLimit)),
    error: () => callbacks.onMemberMissions([])
  });
  services.contacts.availabilityRecipients().pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: recipients => callbacks.onRecipients(recipients),
    error: () => callbacks.onRecipients([])
  });
  services.profiles.list(true).pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: profiles => callbacks.onCvProfiles(profiles.filter(profile => !profile.archived)),
    error: () => callbacks.onCvProfiles([])
  });
  services.emailTemplateService?.list().pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: templates => callbacks.onEmailTemplates(availPersonal.findSortedEmailTemplates(templates)),
    error: () => callbacks.onEmailTemplates([])
  });
  services.userService?.getUserProfile().pipe(takeUntilDestroyed(destroyRef)).subscribe({
    next: profile => callbacks.onUserProfile(profile),
    error: () => callbacks.onUserProfile(null)
  });
}

export function loadMissingClosestCvs(
  contacts: ContactService,
  destroyRef: DestroyRef,
  cvProfiles: CvProfile[],
  recipients: AvailabilityRecipient[] | null,
  closestCv: Map<number, number>,
  batchSize: number,
  onBatchLoaded: () => void
): void {
  if (!cvProfiles.length) {
    return;
  }
  for (const batch of availPersonal.partitionMissingClosestCvIds(recipients, closestCv, batchSize)) {
    contacts.targetCvProfiles(batch).pipe(takeUntilDestroyed(destroyRef)).subscribe({
      next: targets => {
        (Array.isArray(targets) ? targets : []).forEach(target => closestCv.set(target.contactId, target.id));
        onBatchLoaded();
      },
      error: () => undefined
    });
  }
}

export function confirmAndCancelCampaignWaiting(
  confirm: ConfirmDialogService,
  contacts: ContactService,
  notifications: NotificationService,
  destroyRef: DestroyRef,
  cancellingCampaigns: Set<number>,
  campaign: ProspectionCampaign,
  callbacks: { onCancelled: () => void; onDone: () => void }
): void {
  if (cancellingCampaigns.has(campaign.id)) {
    return;
  }
  confirm.confirm({
    messageKey: 'availabilityEmails.cancelCampaignConfirm',
    confirmKey: 'availabilityEmails.cancelCampaignWaiting',
    danger: true
  }).pipe(takeUntilDestroyed(destroyRef)).subscribe(confirmed => {
    if (!confirmed || cancellingCampaigns.has(campaign.id)) {
      return;
    }
    cancellingCampaigns.add(campaign.id);
    callbacks.onDone();
    contacts.cancelCampaignScheduledEmails(campaign.id).pipe(takeUntilDestroyed(destroyRef)).subscribe({
      next: () => {
        cancellingCampaigns.delete(campaign.id);
        notifications.success('availabilityEmails.cancelledAll');
        callbacks.onCancelled();
        callbacks.onDone();
      },
      error: () => {
        cancellingCampaigns.delete(campaign.id);
        notifications.error('availabilityEmails.cancelFailed');
        callbacks.onDone();
      }
    });
  });
}
