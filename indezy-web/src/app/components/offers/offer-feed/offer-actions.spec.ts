import { HttpErrorResponse } from '@angular/common/http';
import { MatDialog } from '@angular/material/dialog';
import { TranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { Offer, OfferApplicationRequest, OfferPublisherBlock, OfferState, OfferView } from '../../../models/offer.models';
import { ProjectDto } from '../../../models/project.models';
import { NotificationService } from '../../../services/notification/notification.service';
import { OfferService } from '../../../services/offer/offer.service';
import { OfferActions, OfferActionsHost } from './offer-actions';

describe('OfferActions', () => {
  function makeOffer(overrides: Partial<Offer> = {}): Offer {
    return {
      id: 42,
      title: 'Staff Java Engineer',
      company: 'Acme Consulting',
      saved: false,
      hidden: false,
      seen: false,
      note: 'initial',
      ...overrides
    } as Offer;
  }

  function setup(view: OfferView = 'FEED', lang = 'fr') {
    const restore = jasmine.createSpy('restore');
    const host: jasmine.SpyObj<OfferActionsHost> & { view: OfferView; importing: Set<number> } = {
      view,
      importing: new Set<number>(),
      patch: jasmine.createSpy('patch'),
      drop: jasmine.createSpy('drop'),
      checkpoint: jasmine.createSpy('checkpoint').and.returnValue(restore)
    };
    const offers = jasmine.createSpyObj<OfferService>('OfferService', [
      'updateState', 'importOffer', 'getQuietly', 'apply', 'withdrawApplication', 'blockPublisher'
    ]);
    const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
    const dialog = jasmine.createSpyObj<MatDialog>('MatDialog', ['open']);
    const translate = jasmine.createSpyObj<TranslateService>('TranslateService', ['getCurrentLang']);
    translate.getCurrentLang.and.returnValue(lang);
    const actions = new OfferActions(host, offers, notifications, dialog, translate);
    return { actions, host, offers, notifications, dialog, translate, restore };
  }

  it('toggles saved/hidden, drops when leaving view, and restores on failure', () => {
    const { actions, host, offers, notifications, restore } = setup('SAVED');
    const offer = makeOffer({ saved: true });
    offers.updateState.and.returnValue(throwError(() => new Error('500')));

    actions.toggleSaved(offer);
    expect(host.patch).toHaveBeenCalledWith(42, { saved: false });
    expect(host.drop).toHaveBeenCalled();
    const dropPred = host.drop.calls.mostRecent().args[0];
    expect(dropPred(offer)).toBeTrue();
    expect(dropPred(makeOffer({ id: 99 }))).toBeFalse();
    expect(restore).toHaveBeenCalled();
    expect(notifications.error).toHaveBeenCalledWith('offers.errors.state');

    offers.updateState.and.returnValue(of({} as OfferState));
    host.view = 'FEED';
    host.drop.calls.reset();
    actions.toggleHidden(makeOffer({ hidden: false }));
    expect(host.drop).toHaveBeenCalled();
    host.drop.calls.reset();
    actions.toggleSaved(makeOffer({ saved: false }));
    expect(host.drop).not.toHaveBeenCalled();
  });

  it('marks unseen offers as seen silently and ignores already seen offers', () => {
    const { actions, host, offers } = setup();
    actions.markSeen(makeOffer({ seen: true }));
    expect(offers.updateState).not.toHaveBeenCalled();

    offers.updateState.and.returnValue(throwError(() => new Error('offline')));
    actions.markSeen(makeOffer({ seen: false }));
    expect(host.patch).toHaveBeenCalledWith(42, { seen: true });
    expect(offers.updateState).toHaveBeenCalledWith(42, { seen: true }, true);
  });

  it('imports offers and handles success, 409 conflict refresh, and generic errors', () => {
    const { actions, host, offers, notifications } = setup();
    const offer = makeOffer();

    offers.importOffer.and.returnValue(of({ id: 77 } as ProjectDto));
    actions.importOffer(offer);
    expect(host.importing.has(42)).toBeFalse();
    expect(host.patch).toHaveBeenCalledWith(42, { importedProjectId: 77, seen: true });
    expect(notifications.success).toHaveBeenCalledWith('offers.notifications.imported', 4000, { role: offer.title });

    offers.importOffer.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    offers.getQuietly.and.returnValue(of(makeOffer({ importedProjectId: 88 })));
    actions.importOffer(offer);
    expect(notifications.error).toHaveBeenCalledWith('offers.errors.alreadyImported');
    expect(host.patch).toHaveBeenCalledWith(42, { importedProjectId: 88 });

    offers.getQuietly.and.returnValue(throwError(() => new Error('down')));
    actions.importOffer(offer);

    offers.importOffer.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    actions.importOffer(offer);
    expect(notifications.error).toHaveBeenCalledWith('offers.errors.import');
  });

  it('applies to offers across cancel, FR/EN, follow-up, 409, and 500 paths', () => {
    const { actions, host, offers, notifications, dialog, translate } = setup('FEED', 'en');
    const offer = makeOffer();

    dialog.open.and.returnValue({ afterClosed: () => of(undefined) } as never);
    actions.applyToOffer(offer);
    expect(offers.apply).not.toHaveBeenCalled();

    const reqWithFollowUp = { appliedOn: '2026-12-01', via: 'EMAIL', followUpInDays: 5 } as OfferApplicationRequest;
    dialog.open.and.returnValue({ afterClosed: () => of(reqWithFollowUp) } as never);
    offers.apply.and.returnValue(of({ application: { appliedOn: '2026-12-01', via: 'EMAIL' }, importedProjectId: 91 } as unknown as OfferState));
    actions.applyToOffer(offer);
    expect(offers.apply).toHaveBeenCalledWith(42, jasmine.objectContaining({ language: 'EN', followUpInDays: 5 }));
    expect(notifications.success).toHaveBeenCalledWith('offers.notifications.appliedWithFollowUp', 6000, { role: offer.title });

    translate.getCurrentLang.and.returnValue('fr');
    const reqNoFollowUp = { appliedOn: '2026-12-01', via: 'EMAIL' } as OfferApplicationRequest;
    dialog.open.and.returnValue({ afterClosed: () => of(reqNoFollowUp) } as never);
    actions.applyToOffer(offer);
    expect(offers.apply).toHaveBeenCalledWith(42, jasmine.objectContaining({ language: 'FR' }));
    expect(notifications.success).toHaveBeenCalledWith('offers.notifications.applied', 6000, { role: offer.title });

    offers.apply.and.returnValue(throwError(() => new HttpErrorResponse({ status: 409 })));
    offers.getQuietly.and.returnValue(of(makeOffer({ importedProjectId: 92, application: { appliedOn: '2026-12-01', via: 'EMAIL' } as never })));
    actions.applyToOffer(offer);
    expect(notifications.error).toHaveBeenCalledWith('offers.errors.alreadyApplied');
    expect(host.patch).toHaveBeenCalledWith(42, jasmine.objectContaining({ importedProjectId: 92 }));

    offers.getQuietly.and.returnValue(throwError(() => new Error('down')));
    actions.applyToOffer(offer);

    offers.apply.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    actions.applyToOffer(offer);
    expect(notifications.error).toHaveBeenCalledWith('offers.errors.apply');
  });

  it('withdraws applications, blocks publishers, and saves notes with rollback on error', () => {
    const { actions, host, offers, notifications, restore } = setup('APPLIED');
    const offer = makeOffer();

    offers.withdrawApplication.and.returnValue(of({} as OfferState));
    actions.withdrawApplication(offer);
    expect(host.drop).toHaveBeenCalled();
    expect(host.drop.calls.mostRecent().args[0](offer)).toBeTrue();
    expect(notifications.success).toHaveBeenCalledWith('offers.notifications.withdrawn', 4000);

    host.view = 'FEED';
    host.drop.calls.reset();
    offers.withdrawApplication.and.returnValue(throwError(() => new Error('500')));
    actions.withdrawApplication(offer);
    expect(host.drop).not.toHaveBeenCalled();
    expect(restore).toHaveBeenCalled();
    expect(notifications.error).toHaveBeenCalledWith('offers.errors.state');

    // blockPublisher: blank company no-op, FEED drops publisher, SAVED keeps, error notifies
    actions.blockPublisher(makeOffer({ company: '' }));
    expect(offers.blockPublisher).not.toHaveBeenCalled();

    offers.blockPublisher.and.returnValue(of({} as OfferPublisherBlock));
    actions.blockPublisher(offer);
    expect(host.drop).toHaveBeenCalled();
    const pubPred = host.drop.calls.mostRecent().args[0];
    expect(pubPred(makeOffer({ company: 'ACME Consulting' }))).toBeTrue();
    expect(pubPred(makeOffer({ company: 'Other ESN' }))).toBeFalse();
    expect(notifications.success).toHaveBeenCalledWith('offers.notifications.publisherBlocked', 6000, { publisher: 'Acme Consulting' });

    host.view = 'SAVED';
    host.drop.calls.reset();
    actions.blockPublisher(offer);
    expect(host.drop).not.toHaveBeenCalled();

    offers.blockPublisher.and.returnValue(throwError(() => new Error('500')));
    actions.blockPublisher(offer);
    expect(notifications.error).toHaveBeenCalledWith('offers.errors.block');

    // saveNote: non-empty, blank -> undefined, server null -> undefined, and error restores previous note
    offers.updateState.and.returnValue(of({ note: 'Saved' } as OfferState));
    actions.saveNote(offer, '  Saved  ');
    expect(host.patch).toHaveBeenCalledWith(42, { note: 'Saved' });

    offers.updateState.and.returnValue(of({ note: null } as unknown as OfferState));
    actions.saveNote(offer, '   ');
    expect(host.patch).toHaveBeenCalledWith(42, { note: undefined });

    offers.updateState.and.returnValue(throwError(() => new Error('500')));
    actions.saveNote(offer, 'New');
    expect(host.patch).toHaveBeenCalledWith(42, { note: 'initial' });
    expect(notifications.error).toHaveBeenCalledWith('offers.errors.note');
  });
});
