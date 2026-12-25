import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { Subject } from 'rxjs';
import { NotificationService } from '../../services/notification/notification.service';
import { HelpPanelComponent } from './help-panel.component';
import { HelpPanelService } from './help-panel.service';

describe('HelpPanelService', () => {
  it('opens the panel at the side on the page\'s article or on a section, replacing open panels and handling errors', async () => {
    const close1 = jasmine.createSpy('close1');
    const after1 = new Subject<void>();
    const close2 = jasmine.createSpy('close2');
    const after2 = new Subject<void>();
    const open = jasmine.createSpy('open').and.returnValues(
      { close: close1, afterClosed: () => after1.asObservable() },
      { close: close2, afterClosed: () => after2.asObservable() }
    );
    const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['error']);
    TestBed.configureTestingModule({
      providers: [
        { provide: MatDialog, useValue: { open } },
        { provide: NotificationService, useValue: notifications }
      ]
    });
    const service = TestBed.inject(HelpPanelService);

    await service.openForPage('/invoices/3');
    expect(open).toHaveBeenCalledWith(HelpPanelComponent, jasmine.objectContaining({ data: { slug: 'invoices-quotes' },
      position: { right: '0', top: '0' }, panelClass: 'help-panel-dialog' }));

    // Opening a second panel closes the first; first closing does not clear activeRef, second closing does
    await service.open({ slug: 'offers', section: { en: 'filter-and-sort', fr: 'filtrer-et-trier' } });
    expect(close1).toHaveBeenCalled();
    expect(open.calls.mostRecent().args[1].data).toEqual({ slug: 'offers', section: { en: 'filter-and-sort', fr: 'filtrer-et-trier' } });
    after1.next();
    after2.next();

    // Error during dialog.open is caught and reported via NotificationService
    open.and.throwError('chunk error');
    await service.open({ slug: 'offers' });
    expect(notifications.error).toHaveBeenCalledWith('help.loadError');

    // Undefined dialog ref falls back to null activeRef, and openForPage catches rejected open()
    open.and.returnValue(undefined);
    await service.open({ slug: 'offers' });
    spyOn(service, 'open').and.returnValue(Promise.reject(new Error('load failed')));
    notifications.error.calls.reset();
    await service.openForPage('/offers');
    expect(notifications.error).toHaveBeenCalledWith('help.loadError');
  });
});
