import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError, Subject } from 'rxjs';

import { NetworkDraft, NetworkPost } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { ConfidentialityGuardService } from '../confidentiality/confidentiality-guard.service';
import { NetworkDraftsComponent } from './network-drafts.component';
import { stubNetworkNav } from '../nav/network-nav.stub';

describe('NetworkDraftsComponent', () => {
  let network: jasmine.SpyObj<NetworkService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;
  let confidentiality: jasmine.SpyObj<ConfidentialityGuardService>;
  const drafts: NetworkDraft[] = [{ id: 2, text: 'Lundi', scheduledAt: '2026-11-16T08:00:00Z', updatedAt: '2026-11-14T10:00:00' },
    { id: 1, text: 'À relire', scheduledAt: null, updatedAt: '2026-11-14T09:00:00' }];

  function create(answer = of(drafts)) {
    network = jasmine.createSpyObj('NetworkService', ['drafts', 'updateDraft', 'publishDraft', 'deleteDraft']);
    network.drafts.and.returnValue(answer);
    notifications = jasmine.createSpyObj('NotificationService', ['success', 'error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    confidentiality = jasmine.createSpyObj('ConfidentialityGuardService', ['review']);
    confidentiality.review.and.callFake((text: string) => of({ action: 'publish', text }));
    TestBed.configureTestingModule({
      imports: [NetworkDraftsComponent, TranslateModule.forRoot()],
      providers: [
        { provide: NetworkService, useValue: network },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: ConfidentialityGuardService, useValue: confidentiality }
      ]
    });
    stubNetworkNav(NetworkDraftsComponent);
    const fixture = TestBed.createComponent(NetworkDraftsComponent);
    fixture.detectChanges();
    return fixture;
  }

  it('lists the drafts, publishes one now and deletes one once confirmed', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-draft="2"] .when')?.textContent).toContain('network.drafts.scheduledFor');
    expect(element.querySelector('[data-draft="1"] .when')?.textContent).toContain('network.drafts.kept');
    network.publishDraft.and.returnValue(of({} as NetworkPost));
    (element.querySelector('[data-draft="2"] [data-draft-publish]') as HTMLButtonElement).click();
    expect(network.publishDraft).toHaveBeenCalledWith(2);
    expect(component.drafts.map(draft => draft.id)).toEqual([1]);
    network.publishDraft.and.returnValue(of({ held: true }));
    component.publish(drafts[1]);
    expect(notifications.success).toHaveBeenCalledWith('network.feed.held');
    expect(component.drafts).toEqual([]);
    network.publishDraft.and.returnValue(throwError(() => new Error('down')));
    component.publish(drafts[1]);
    expect(notifications.error).toHaveBeenCalledWith('network.feed.postError');
    confirm.confirm.and.returnValue(of(false));
    component.remove(drafts[1]);
    expect(network.deleteDraft).not.toHaveBeenCalled();
    confirm.confirm.and.returnValue(of(true));
    network.deleteDraft.and.returnValue(of(undefined));
    component.remove(drafts[1]);
    fixture.detectChanges();
    expect(element.querySelector('[data-drafts-empty]')).not.toBeNull();
    network.deleteDraft.and.returnValue(throwError(() => new Error('down')));
    component.remove(drafts[0]);
    expect(notifications.error).toHaveBeenCalledWith('common.deleteError');
  });

  it('publishes a draft once when it is clicked twice while it goes', () => {
    const fixture = create();
    const component = fixture.componentInstance;
    const answer = new Subject<NetworkPost | { held: true }>();
    network.publishDraft.and.returnValue(answer);
    component.publish(drafts[0]);
    component.publish(drafts[0]);
    expect(network.publishDraft).toHaveBeenCalledTimes(1);
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('[data-draft="2"] [data-draft-publish]')!.disabled).toBeTrue();
    answer.next({ id: 9 } as NetworkPost);
    answer.complete();
    expect(component.publishing.size).toBe(0);
    expect(component.drafts.map(draft => draft.id)).toEqual([1]);
  });

  it('edits and reschedules drafts, handling validation, 400 scheduleError, and generic saveError', () => {
    const fixture = create();
    const comp = fixture.componentInstance;

    // Start edit on scheduled draft populates local datetime input
    comp.startEdit(drafts[0]);
    expect(comp.editingId).toBe(2);
    expect(comp.editText.value).toBe('Lundi');
    expect(comp.editScheduleAt.value).toMatch(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/);

    // Clear schedule and cancel edit
    comp.clearSchedule();
    expect(comp.editScheduleAt.value).toBe('');
    comp.cancelEdit();
    expect(comp.editingId).toBeNull();

    // Invalid ISO date produces empty schedule input
    comp.startEdit({ ...drafts[1], scheduledAt: 'not-a-date' });
    expect(comp.editScheduleAt.value).toBe('');

    // Whitespace-only edit is ignored
    comp.editText.setValue('   ');
    comp.saveEdit(drafts[1]);
    expect(network.updateDraft).not.toHaveBeenCalled();

    // Successful save with schedule updates list and clears editingId
    comp.startEdit(drafts[0]);
    comp.editText.setValue('  Mardi matin  ');
    const updated: NetworkDraft = { ...drafts[0], text: 'Mardi matin' };
    network.updateDraft.and.returnValue(of(updated));
    comp.saveEdit(drafts[0]);
    expect(network.updateDraft).toHaveBeenCalled();
    expect(comp.editingId).toBeNull();
    expect(comp.drafts[0].text).toBe('Mardi matin');
    expect(notifications.success).toHaveBeenCalledWith('network.drafts.updated');

    // 400 maps to scheduleError, 500 maps to saveError
    comp.startEdit(drafts[1]);
    comp.editText.setValue('Nouveau texte');
    network.updateDraft.and.returnValue(throwError(() => new HttpErrorResponse({ status: 400 })));
    comp.saveEdit(drafts[1]);
    expect(notifications.error).toHaveBeenCalledWith('network.drafts.scheduleError');

    network.updateDraft.and.returnValue(throwError(() => new HttpErrorResponse({ status: 500 })));
    comp.saveEdit(drafts[1]);
    expect(notifications.error).toHaveBeenCalledWith('network.drafts.saveError');
  });

  it('handles confidentiality review cancellation and anonymization edits before publishing', () => {
    const fixture = create();
    const comp = fixture.componentInstance;

    // Cancelled review clears publishing flag without calling publishDraft
    confidentiality.review.and.returnValue(of(null));
    comp.publish(drafts[0]);
    expect(comp.publishing.size).toBe(0);
    expect(network.publishDraft).not.toHaveBeenCalled();

    // Edit choice preserves all lines of a multi-line draft while stripping appended details
    const multiDraft: NetworkDraft = { ...drafts[0], text: 'Paragraphe 1\nParagraphe 2 chez Acme' };
    confidentiality.review.and.returnValue(of({ action: 'edit', text: 'Paragraphe 1\nParagraphe 2 chez [client]\nLead Java' }));
    const anonymized: NetworkDraft = { ...multiDraft, text: 'Paragraphe 1\nParagraphe 2 chez [client]' };
    network.updateDraft.and.returnValue(of(anonymized));
    comp.publish(multiDraft);
    expect(network.updateDraft).toHaveBeenCalledWith(
      multiDraft.id, 'Paragraphe 1\nParagraphe 2 chez [client]', multiDraft.scheduledAt, multiDraft.kind, multiDraft.details, multiDraft.poll);
    expect(comp.drafts[0].text).toBe('Paragraphe 1\nParagraphe 2 chez [client]');
    expect(notifications.success).toHaveBeenCalledWith('network.confidentiality.anonymized');

    // Empty edit text falls back to original draft.text; error while saving notifies saveError
    confidentiality.review.and.returnValue(of({ action: 'edit', text: '' }));
    network.updateDraft.and.returnValue(throwError(() => new Error('save failed')));
    comp.publish(drafts[0]);
    expect(network.updateDraft).toHaveBeenCalledWith(
      drafts[0].id, drafts[0].text, drafts[0].scheduledAt, drafts[0].kind, drafts[0].details, drafts[0].poll);
    expect(notifications.error).toHaveBeenCalledWith('network.drafts.saveError');
    expect(comp.publishing.size).toBe(0);
  });

  it('says when the drafts cannot be loaded', () => {
    create(throwError(() => new Error('down')));
    expect(notifications.error).toHaveBeenCalledWith('network.drafts.loadError');
  });

  it('leaves out the bar and the title once a tab of the reader\'s page', () => {
    network = jasmine.createSpyObj('NetworkService', ['drafts']);
    network.drafts.and.returnValue(of(drafts));
    TestBed.configureTestingModule({
      imports: [NetworkDraftsComponent, TranslateModule.forRoot()],
      providers: [{ provide: NetworkService, useValue: network },
        { provide: NotificationService, useValue: jasmine.createSpyObj('NotificationService', ['error']) },
        { provide: ConfirmDialogService, useValue: jasmine.createSpyObj('ConfirmDialogService', ['confirm']) }]
    });
    stubNetworkNav(NetworkDraftsComponent);
    const fixture = TestBed.createComponent(NetworkDraftsComponent);
    fixture.componentRef.setInput('embedded', true);
    fixture.detectChanges();
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[data-network-nav]')).toBeNull();
    expect(element.querySelector('app-page-header')).toBeNull();
    expect(element.querySelector('[data-draft="2"]')).not.toBeNull();
  });
});
