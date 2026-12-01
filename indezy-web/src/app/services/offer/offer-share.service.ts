import { Injectable, inject } from '@angular/core';
import { DOCUMENT, Location } from '@angular/common';
import { Router } from '@angular/router';
import { CopyService } from '../../shared/services/copy.service';

/** Copies the address of an offer's own page (`/offers/{id}`), to share it. */
@Injectable({ providedIn: 'root' })
export class OfferShareService {
  private readonly copier = inject(CopyService);
  private readonly router = inject(Router);
  private readonly location = inject(Location);
  private readonly document = inject(DOCUMENT);

  /** The full address of the offer's page. */
  pageUrl(offerId: number): string {
    const path = this.location.prepareExternalUrl(this.router.serializeUrl(this.router.createUrlTree(['/offers', offerId])));
    return new URL(path, this.document.baseURI).href;
  }

  copyLink(offerId: number): void {
    this.copier.copy(this.pageUrl(offerId), 'offers.share.copied', 'offers.share.failed');
  }
}
