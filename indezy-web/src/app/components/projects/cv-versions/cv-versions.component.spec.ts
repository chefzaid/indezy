import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { Subject, of, throwError } from 'rxjs';
import { CvVersion } from '../../../models';
import { CvVersionService } from '../../../services/cv-profile/cv-version.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { ConfirmDialogService } from '../../../shared/services/confirm-dialog.service';
import { CvVersionsComponent } from './cv-versions.component';

const VERSION: CvVersion = { id: 3, projectId: 42, label: 'Sent to ESN Alpha', language: 'FR', createdAt: '2026-11-28T10:00:00',
  wording: { headline: 'Lead Kafka', summary: null, skills: [], missions: [], positions: [] } };

describe('CvVersionsComponent', () => {
  let service: jasmine.SpyObj<CvVersionService> & { changed: Subject<number> };
  let notifications: jasmine.SpyObj<NotificationService>;
  let confirm: jasmine.SpyObj<ConfirmDialogService>;

  function create(versions: CvVersion[] = [VERSION]): { component: CvVersionsComponent; element: () => HTMLElement } {
    service = Object.assign(jasmine.createSpyObj<CvVersionService>('CvVersionService', ['list', 'dossier', 'remove']), { changed: new Subject<number>() });
    service.list.and.returnValue(of(versions));
    notifications = jasmine.createSpyObj('NotificationService', ['error']);
    confirm = jasmine.createSpyObj('ConfirmDialogService', ['confirm']);
    TestBed.configureTestingModule({
      imports: [CvVersionsComponent, TranslateModule.forRoot()],
      providers: [{ provide: CvVersionService, useValue: service }, { provide: NotificationService, useValue: notifications },
        { provide: ConfirmDialogService, useValue: confirm }]
    });
    const fixture = TestBed.createComponent(CvVersionsComponent);
    fixture.componentRef.setInput('projectId', 42);
    fixture.detectChanges();
    return { component: fixture.componentInstance, element: () => {
      fixture.detectChanges();
      return fixture.nativeElement as HTMLElement;
    } };
  }

  it('lists the opportunity\'s versions, and reloads once one is kept from the review', () => {
    const { element } = create();
    expect(element().querySelector('[data-cv-version="3"]')?.textContent).toContain('Sent to ESN Alpha');
    service.changed.next(7);
    expect(service.list).toHaveBeenCalledTimes(1);
    service.changed.next(42);
    expect(service.list).toHaveBeenCalledTimes(2);
  });

  it('shows nothing without a version', () => {
    expect(create([]).element().querySelector('[data-cv-versions]')).toBeNull();
  });

  it('downloads a version named after its date, and deletes one once confirmed', () => {
    const { component } = create();
    const link = document.createElement('a');
    spyOn(document, 'createElement').and.returnValue(link);
    spyOn(link, 'click');
    service.dossier.and.returnValue(of(new Blob(['%PDF'])));
    component.download(VERSION, 'ANONYMOUS', 'DOCX');
    expect(service.dossier).toHaveBeenCalledWith(42, 3, 'ANONYMOUS', 'DOCX');
    expect(link.download).toBe('cv-version-2026-11-28-anonymous.docx');
    service.dossier.and.returnValue(throwError(() => new Error('down')));
    component.download(VERSION, 'NAMED', 'PDF');
    expect(notifications.error).toHaveBeenCalledWith('profile.dossier.error');

    confirm.confirm.and.returnValue(of(true));
    service.remove.and.returnValue(of(undefined));
    component.remove(VERSION);
    expect(service.remove).toHaveBeenCalledWith(42, 3);
  });
});
