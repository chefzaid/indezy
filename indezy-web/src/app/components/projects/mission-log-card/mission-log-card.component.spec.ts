import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { of } from 'rxjs';
import { MissionLogService } from '../../../services/mission-log/mission-log.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { CopyService } from '../../../shared/services/copy.service';
import { MissionLogCardComponent } from './mission-log-card.component';

describe('MissionLogCardComponent', () => {
  it('loads entries, creates a weekly entry, and synthesizes bullets', () => {
    const service = jasmine.createSpyObj<MissionLogService>('MissionLogService', ['list', 'create', 'delete', 'synthesize']);
    service.list.and.returnValue(of([]));
    service.create.and.returnValue(of({
      id: 1, projectId: 10, weekStart: '2026-10-05',
      summary: 'Shipped Kubernetes migration', impactTags: ['K8s'], includeInCra: true
    }));
    service.synthesize.and.returnValue(of({
      usedAi: false, entriesCount: 1, bullets: ['[K8s] Shipped Kubernetes migration'], renewalPitch: 'Strong impact'
    }));
    const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
    const copier = jasmine.createSpyObj<CopyService>('CopyService', ['copy']);

    TestBed.configureTestingModule({
      imports: [MissionLogCardComponent, TranslateModule.forRoot()],
      providers: [
        { provide: MissionLogService, useValue: service },
        { provide: NotificationService, useValue: notifications },
        { provide: CopyService, useValue: copier }
      ]
    });

    const fixture = TestBed.createComponent(MissionLogCardComponent);
    const comp = fixture.componentInstance;
    comp.projectId = 10;
    comp.load();
    comp.summary.set('Shipped Kubernetes migration');
    comp.tagsInput.set('K8s');
    comp.addEntry();
    expect(comp.entries().length).toBe(1);

    comp.synthesize();
    expect(comp.synthesis()?.bullets[0]).toContain('K8s');
  });
});
