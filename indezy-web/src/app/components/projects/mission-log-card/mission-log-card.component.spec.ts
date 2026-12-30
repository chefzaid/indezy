import { SimpleChange } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { MissionLogService } from '../../../services/mission-log/mission-log.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CopyService } from '../../../shared/services/copy.service';
import { MissionLogCardComponent } from './mission-log-card.component';

describe('MissionLogCardComponent', () => {
  it('loads entries, creates/removes entries, synthesizes and copies bullets, and handles guards/errors', () => {
    const entry = {
      id: 1, projectId: 10, weekStart: '2026-10-05',
      summary: 'Shipped Kubernetes migration', impactTags: ['K8s'], includeInCra: true
    };
    const service = jasmine.createSpyObj<MissionLogService>('MissionLogService', ['list', 'create', 'delete', 'synthesize']);
    service.list.and.returnValue(of([]));
    service.create.and.returnValue(of(entry));
    service.delete.and.returnValue(of(undefined));
    service.synthesize.and.returnValue(of({
      usedAi: false, entriesCount: 1, bullets: ['[K8s] Shipped Kubernetes migration'], renewalPitch: 'Strong impact'
    }));
    const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
    const confirm = jasmine.createSpyObj<ConfirmDialogService>('ConfirmDialogService', ['confirm']);
    confirm.confirm.and.returnValue(of(true));
    const copier = jasmine.createSpyObj<CopyService>('CopyService', ['copy']);

    TestBed.configureTestingModule({
      imports: [MissionLogCardComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MissionLogService, useValue: service },
        { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm },
        { provide: CopyService, useValue: copier }
      ]
    });

    const fixture = TestBed.createComponent(MissionLogCardComponent);
    const comp = fixture.componentInstance;
    comp.ngOnChanges({ projectId: new SimpleChange(undefined, 0, true) });
    expect(service.list).not.toHaveBeenCalled();

    comp.projectId = 10;
    comp.ngOnChanges({ projectId: new SimpleChange(0, 10, false) });
    expect(service.list).toHaveBeenCalledWith(10);

    // Blank summary guard
    comp.summary.set('   ');
    comp.addEntry();
    expect(service.create).not.toHaveBeenCalled();

    comp.summary.set('Shipped Kubernetes migration');
    comp.tagsInput.set('K8s');
    comp.addEntry();
    expect(comp.entries().length).toBe(1);
    expect(notifications.success).toHaveBeenCalledWith('missionLog.saved');

    // Synthesis + copySynthesis (with & without renewalPitch)
    comp.synthesize();
    const synth = comp.synthesis()!;
    expect(synth.bullets[0]).toContain('K8s');
    comp.copySynthesis(synth);
    expect(copier.copy).toHaveBeenCalledWith('• [K8s] Shipped Kubernetes migration\n\nStrong impact', 'missionLog.copied', 'missionLog.copyFailed');
    comp.copySynthesis({ ...synth, renewalPitch: '' });
    expect(copier.copy).toHaveBeenCalledWith('• [K8s] Shipped Kubernetes migration', 'missionLog.copied', 'missionLog.copyFailed');

    // remove success & error
    comp.remove(entry);
    expect(comp.entries().length).toBe(0);
    service.delete.and.returnValue(throwError(() => new Error('500')));
    comp.remove(entry);
    expect(notifications.error).toHaveBeenCalledWith('missionLog.deleteError');

    // Error paths for list, create, synthesize
    service.list.and.returnValue(throwError(() => new Error('500')));
    comp.load();
    expect(comp.loading()).toBeFalse();

    service.create.and.returnValue(throwError(() => new Error('500')));
    comp.summary.set('Retry');
    comp.addEntry();
    expect(comp.saving()).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('missionLog.saveError');

    service.synthesize.and.returnValue(throwError(() => new Error('500')));
    comp.synthesize();
    expect(comp.synthesizing()).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('missionLog.synthError');
  });
});
