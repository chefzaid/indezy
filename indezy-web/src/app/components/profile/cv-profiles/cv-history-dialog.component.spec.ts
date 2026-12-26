import { TestBed } from '@angular/core/testing';
import { MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { CvProfile, CvProfileRevision, CvProfileSources } from '../../../models';
import { CvProfileService } from '../../../services/cv-profile/cv-profile.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CvHistoryDialogComponent, historyBlocks, historyRows } from './cv-history-dialog.component';

const PROFILE: CvProfile = { id: 4, name: 'Backend', isDefault: true, language: 'FR', headline: 'Architecte Kafka', summary: null, skills: null,
  missions: [{ id: 42, text: 'Flux temps réel critiques.' }], positions: null, updatedAt: null, style: 'MODERN', accent: '#1A73E8' };
const SOURCES: CvProfileSources = { headline: null, summary: null, skills: [], missions: [{ id: 42, title: 'Lead Kafka', description: null }],
  positions: [] };
const REVISION: CvProfileRevision = { id: 9, profileId: 4, kind: 'EDIT', createdAt: '2026-11-28T10:00:00', details: { name: 'Backend',
  language: 'FR', headline: 'Lead Kafka', summary: null, skills: ['Java'], missions: [{ id: 42, text: 'Flux temps réel.' }], positions: null,
  style: 'CLASSIC', accent: null } };

describe('historyRows', () => {
  it('keeps the settings worded differently then and now, items named after their source', () => {
    const rows = historyRows(historyBlocks(REVISION.details, SOURCES, 'all'), historyBlocks(PROFILE, SOURCES, 'all'));
    expect(rows.map(row => row.key)).toEqual(['headline', 'skills', 'look', 'missions-42']);
    expect(rows[3].params).toEqual({ title: 'Lead Kafka' });
    expect(rows[1].segments.map(segment => segment.kind)).toContain('removed');
    // An item only one of them shows, and an unknown one numbered.
    const only = historyRows(historyBlocks({ ...REVISION.details, missions: null }, null, 'all'), historyBlocks(PROFILE, null, 'all'));
    expect(only.find(row => row.key === 'missions-42')?.params).toEqual({ title: '#42' });
    // Language, photo, availability, daily rate and section toggles are compared too.
    const toggled = historyRows(
      historyBlocks({ ...PROFILE, language: 'EN', photo: true, availability: 'Janvier', dailyRate: 700, showEducation: false }, null, 'all'),
      historyBlocks(PROFILE, null, 'all'));
    expect(toggled.map(row => row.key)).toEqual(['language', 'photo', 'availability', 'dailyRate', 'sections']);
  });
});

describe('CvHistoryDialogComponent', () => {
  function create(revisions = of([REVISION]), confirmed = true) {
    const service = jasmine.createSpyObj<CvProfileService>('CvProfileService', ['history', 'sources', 'restore']);
    service.history.and.returnValue(revisions);
    service.sources.and.returnValue(of(SOURCES));
    service.restore.and.returnValue(of(PROFILE));
    const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
    const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(confirmed));
    const dialogRef = jasmine.createSpyObj<MatDialogRef<CvHistoryDialogComponent, boolean>>('MatDialogRef', ['close']);
    TestBed.configureTestingModule({
      imports: [CvHistoryDialogComponent, TranslateModule.forRoot()],
      providers: [{ provide: MAT_DIALOG_DATA, useValue: { profile: PROFILE } }, { provide: CvProfileService, useValue: service },
        { provide: NotificationService, useValue: notifications }, { provide: ConfirmDialogService, useValue: confirm },
        { provide: MatDialogRef, useValue: dialogRef }, { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }]
    });
    const fixture = TestBed.createComponent(CvHistoryDialogComponent);
    fixture.detectChanges();
    return { component: fixture.componentInstance, service, notifications, dialogRef, element: () => {
      fixture.detectChanges();
      return fixture.nativeElement as HTMLElement;
    } };
  }

  it('lists the revisions, compares one with now and restores it once confirmed', () => {
    const { component, element, service, dialogRef, notifications } = create();
    expect(element().querySelector('[data-cv-revision="9"]')).not.toBeNull();
    component.toggle(REVISION);
    expect(element().querySelector('[data-cv-revision-row="headline"] del')?.textContent).toContain('Lead');
    expect(element().querySelector('[data-cv-revision-row="missions-42"] ins')?.textContent).toContain('critiques');
    component.toggle(REVISION);
    expect(component.shown).toBeNull();
    component.restore(REVISION);
    expect(service.restore).toHaveBeenCalledWith(4, 9);
    expect(notifications.success).toHaveBeenCalledWith('cvHistory.restored');
    expect(dialogRef.close).toHaveBeenCalledWith(true);
  });

  it('says when a revision reads as now, when there is none, and when it cannot restore', () => {
    const same = { ...REVISION, details: { ...PROFILE } };
    const { component, element, service, notifications } = create(of([same]));
    component.toggle(same);
    expect(element().querySelector('[data-cv-revision-same]')).not.toBeNull();
    service.restore.and.returnValue(throwError(() => new Error('down')));
    component.restore(same);
    expect(notifications.error).toHaveBeenCalledWith('cvHistory.error');
    expect(component.restoring).toBeFalse();
    TestBed.resetTestingModule();
    expect(create(of([])).element().querySelector('[data-cv-history-none]')).not.toBeNull();
    TestBed.resetTestingModule();
    const failed = create(throwError(() => new Error('down')));
    expect(failed.component.revisions).toEqual([]);
    expect(failed.notifications.error).toHaveBeenCalledWith('cvHistory.error');
  });

  it('covers all section toggles, missing fields, removed items, sources failure, and restore cancel', () => {
    // historyBlocks defaults & all show* === false branches + item with null text + removed/added items
    const minimal: CvProfile = {
      id: 5, name: undefined as unknown as string, isDefault: false, language: undefined as unknown as 'FR', headline: null, summary: null, skills: null,
      missions: [{ id: 1, text: null as unknown as string }], positions: [{ id: 2, text: 'Old role' }], updatedAt: null,
      style: undefined as unknown as 'CLASSIC', accent: null, photo: false, availability: null, dailyRate: null,
      showSummary: false, showEducation: false, showCertifications: false, showLanguages: false
    };
    const blocks = historyBlocks(minimal, SOURCES, 'All', {
      on: 'Oui', off: 'Non', education: 'Formation', certifications: 'Certs', languages: 'Langues'
    });
    expect(blocks.find(b => b.key === 'sections')?.text).toContain('Summary: Non');
    expect(blocks.find(b => b.key === 'language')?.text).toBe('FR');
    expect(blocks.find(b => b.key === 'look')?.text).toBe('CLASSIC');

    // historyRows when a block only exists in `before` (removed) or has blank text in `now` (ignored)
    const rows = historyRows(
      [{ key: 'positions-2', label: 'cvHistory.positions', text: 'Old role' }],
      [{ key: 'positions-3', label: 'cvHistory.positions', text: '   ' }]
    );
    expect(rows.map(r => r.key)).toEqual(['positions-2']);

    // Cancel restore does not call service.restore; sources() error falls back to null sources
    TestBed.resetTestingModule();
    const cancelled = create(of([REVISION]), false);
    cancelled.component.restore(REVISION);
    expect(cancelled.service.restore).not.toHaveBeenCalled();

    TestBed.resetTestingModule();
    const service = jasmine.createSpyObj<CvProfileService>('CvProfileService', ['history', 'sources', 'restore']);
    service.history.and.returnValue(of([REVISION]));
    service.sources.and.returnValue(throwError(() => new Error('sources down')));
    TestBed.configureTestingModule({
      imports: [CvHistoryDialogComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MAT_DIALOG_DATA, useValue: { profile: PROFILE } },
        { provide: CvProfileService, useValue: service },
        { provide: NotificationService, useValue: jasmine.createSpyObj('NotificationService', ['success', 'error']) },
        { provide: ConfirmDialogService, useValue: jasmine.createSpyObj('ConfirmDialogService', ['confirm']) },
        { provide: MatDialogRef, useValue: jasmine.createSpyObj('MatDialogRef', ['close']) },
        { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } }
      ]
    });
    const fix = TestBed.createComponent(CvHistoryDialogComponent);
    fix.detectChanges();
    expect(fix.componentInstance.revisions?.length).toBe(1);
  });
});
