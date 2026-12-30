import { Location } from '@angular/common';
import { FormGroup } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { ActivatedRoute } from '@angular/router';
import { TranslateService } from '@ngx-translate/core';
import { Subject, takeUntil } from 'rxjs';
import { ClientDto, OfferLink } from '../../../models';
import { AiPostingDialogComponent, AiPostingDialogData, AiPostingResult } from './ai-posting-dialog/ai-posting-dialog.component';
import { buildPostingOfferLink } from './project-form.util';
import { buildOfferLinkPrefill, parseCapturedPosting } from './project-posting-prefill.helper';

export interface ProjectFormOfferPrefillHost {
  readonly projectForm: FormGroup;
  readonly clients: ClientDto[];
  readonly intermediaries: ClientDto[];
  readonly initialLink: string | null;
  readonly capturedPosting: string | null;
  readonly NEW_RECORD: number;
  readonly destroy$: Subject<void>;
  readonly dialog: MatDialog;
  readonly location: Location;
  readonly route: ActivatedRoute;
  readonly translate: TranslateService;
  offerLink?: OfferLink;
  newClientName?: string;
  newClientIsFinal?: boolean;
  newMiddlemanName?: string;
  newSourceName?: string;
  applyPricingKind(kind: 'REGIE' | 'FORFAIT' | null): void;
}

/**
 * Handles offer lookup prefill, browser-extension captured postings, AI posting extraction, and offer unlinking for
 * {@link ProjectFormComponent}.
 */
export class ProjectFormOfferPrefillHelper {
  constructor(private readonly host: ProjectFormOfferPrefillHost) {}

  keepExternalLink(url: string): void {
    const existing = (this.host.projectForm.get('link')?.value as string | null | undefined)?.trim();
    if (!existing && url) {
      this.host.projectForm.patchValue({ link: url });
      this.host.projectForm.markAsDirty();
    }
  }

  fillFromOffer(link: OfferLink): void {
    const existingDescription = (this.host.projectForm.get('description')?.value as string | null | undefined)?.trim() ?? '';
    const existingLink = (this.host.projectForm.get('link')?.value as string | null | undefined)?.trim() ?? '';
    const prefill = buildOfferLinkPrefill(link, {
      existingDescription,
      existingLink,
      initialLink: this.host.initialLink,
      capturedPosting: this.host.capturedPosting,
      newRecordSentinel: this.host.NEW_RECORD
    });
    if (!prefill) {
      return;
    }
    this.host.offerLink = link;
    this.host.newClientName = prefill.newClientName;
    this.host.newClientIsFinal = prefill.newClientIsFinal;
    this.host.newMiddlemanName = prefill.newMiddlemanName;
    this.host.newSourceName = prefill.newSourceName;
    this.host.projectForm.patchValue(prefill.patch);
    this.host.applyPricingKind(prefill.pricingKind);
    this.host.projectForm.markAsDirty();
  }

  useSuggestedRate(rate: number): void {
    this.host.projectForm.patchValue({ dailyRate: rate });
    this.host.projectForm.controls['dailyRate'].markAsDirty();
  }

  readPosting(prefill?: string | null): void {
    const initialText = (prefill ?? this.host.capturedPosting ?? '').trim();
    const data: AiPostingDialogData | undefined = initialText ? { initialText } : undefined;
    this.host.dialog.open(AiPostingDialogComponent, { width: '720px', maxWidth: '95vw', autoFocus: 'textarea', data })
      .afterClosed()
      .pipe(takeUntil(this.host.destroy$))
      .subscribe((result?: AiPostingResult) => {
        if (result) {
          this.fillFromPosting(result);
        }
      });
  }

  readCapturedPosting(): string | null {
    const { text, fromFragment } = parseCapturedPosting(
      this.host.route.snapshot.fragment,
      this.host.route.snapshot.queryParamMap.get('posting')
    );
    if (fromFragment) {
      this.host.location.replaceState(this.host.location.path(false));
    }
    return text;
  }

  fillFromPosting({ posting, text }: AiPostingResult): void {
    if (!posting) {
      this.host.projectForm.patchValue({ description: text });
      this.host.projectForm.markAsDirty();
      return;
    }
    this.fillFromOffer(buildPostingOfferLink(posting, text, this.host.clients, this.host.intermediaries, {
      unknownCompany: this.host.translate.instant('ai.posting.unknownCompany'),
      site: this.host.translate.instant('ai.posting.site'),
      sourceName: this.host.translate.instant('ai.posting.sourceName')
    }));
  }

  unlinkOffer(): void {
    const { clientId, middlemanId, sourceId } = this.host.projectForm.value;
    this.host.projectForm.patchValue({
      clientId: clientId === this.host.NEW_RECORD ? null : clientId,
      middlemanId: middlemanId === this.host.NEW_RECORD ? null : middlemanId,
      sourceId: sourceId === this.host.NEW_RECORD ? null : sourceId
    });
    this.host.offerLink = undefined;
    this.host.newClientName = undefined;
    this.host.newClientIsFinal = undefined;
    this.host.newMiddlemanName = undefined;
    this.host.newSourceName = undefined;
  }
}
