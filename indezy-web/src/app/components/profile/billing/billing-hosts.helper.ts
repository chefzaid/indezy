import { DestroyRef } from '@angular/core';
import { FormGroup } from '@angular/forms';
import { Subscription } from 'rxjs';
import { BillingIdentity } from '../../../models';
import { BillingService } from '../../../services/billing/billing.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { BillingPreviewHost, BillingSaveHost } from './billing-design-and-preview.helper';

/** The fields of the header and footer zones, which take placeholders. */
export type ZoneControl = 'footer' | 'footerCenter' | 'footerRight' | 'pageHeaderLeft' | 'pageHeaderRight';

export const ZONE_PLACEHOLDER_LIST = [
  '{{logo}}', '{{page}}', '{{pages}}', '{{document.title}}', '{{document.number}}', '{{document.issueDate}}',
  '{{document.dueDate}}', '{{seller.name}}', '{{seller.siret}}', '{{seller.vatNumber}}'
];

export interface BillingHostsOwner {
  readonly form: FormGroup;
  readonly accentTooPale: boolean;
  readonly quoteAccentTooPale: boolean;
  readonly assets?: { assetBusy: boolean };
  saving: boolean;
  previewing: boolean;
  previewQuote: boolean | null;
  previewPages: number;
  previewUrls: string[];
}

export interface BillingHostsCallbacks {
  readonly billing: BillingService;
  readonly notifications: NotificationService;
  readonly destroyRef: DestroyRef;
  isDestroyed(): boolean;
  getPreviewPending(): boolean;
  setPreviewPending(value: boolean): void;
  getPreviewSub(): Subscription | undefined;
  setPreviewSub(value: Subscription | undefined): void;
  formIdentity(): BillingIdentity;
  show(identity: BillingIdentity): void;
  reload(): void;
  emitUserMutated(): void;
  revokePreview(): void;
}

export function buildBillingSaveHost(owner: BillingHostsOwner, cb: BillingHostsCallbacks): BillingSaveHost {
  return {
    billing: cb.billing,
    notifications: cb.notifications,
    destroyRef: cb.destroyRef,
    formDisabled: owner.form.disabled,
    formInvalid: owner.form.invalid,
    accentTooPale: owner.accentTooPale,
    quoteAccentTooPale: owner.quoteAccentTooPale,
    assetBusy: owner.assets?.assetBusy ?? false,
    get saving(): boolean { return owner.saving; },
    set saving(value: boolean) { owner.saving = value; },
    markAllAsTouched: () => owner.form.markAllAsTouched(),
    formIdentity: cb.formIdentity,
    show: cb.show,
    reload: cb.reload,
    emitUserMutated: cb.emitUserMutated
  };
}

export function buildBillingPreviewHost(owner: BillingHostsOwner, cb: BillingHostsCallbacks, maxPages: number): BillingPreviewHost {
  return {
    billing: cb.billing,
    notifications: cb.notifications,
    destroyRef: cb.destroyRef,
    get formDisabled(): boolean { return owner.form.disabled; },
    get formInvalid(): boolean { return owner.form.invalid; },
    get formValid(): boolean { return owner.form.valid; },
    get destroyed(): boolean { return cb.isDestroyed(); },
    maxPages,
    get previewing(): boolean { return owner.previewing; },
    set previewing(value: boolean) { owner.previewing = value; },
    get previewQuote(): boolean | null { return owner.previewQuote; },
    set previewQuote(value: boolean | null) { owner.previewQuote = value; },
    get previewPending(): boolean { return cb.getPreviewPending(); },
    set previewPending(value: boolean) { cb.setPreviewPending(value); },
    get previewPages(): number { return owner.previewPages; },
    set previewPages(value: number) { owner.previewPages = value; },
    get previewUrls(): string[] { return owner.previewUrls; },
    set previewUrls(value: string[]) { owner.previewUrls = value; },
    get previewSub(): Subscription | undefined { return cb.getPreviewSub(); },
    set previewSub(value: Subscription | undefined) { cb.setPreviewSub(value); },
    markAllAsTouched: () => owner.form.markAllAsTouched(),
    formIdentity: cb.formIdentity,
    revokePreview: cb.revokePreview
  };
}
