import { TestBed } from '@angular/core/testing';
import { Clipboard } from '@angular/cdk/clipboard';

import { NotificationService } from '../../services/notification/notification.service';
import { CopyService } from './copy.service';

describe('CopyService', () => {
  it('says the text was copied, or that it could not be, to copy it by hand', () => {
    const clipboard = jasmine.createSpyObj<Clipboard>('Clipboard', ['copy']);
    const notifications = jasmine.createSpyObj<NotificationService>('NotificationService', ['success', 'error']);
    TestBed.configureTestingModule({ providers: [{ provide: Clipboard, useValue: clipboard }, { provide: NotificationService, useValue: notifications }] });
    const copier = TestBed.inject(CopyService);

    clipboard.copy.and.returnValue(true);
    expect(copier.copy('https://indezy.fr/p/ada', 'booking.copied')).toBeTrue();
    expect(clipboard.copy).toHaveBeenCalledWith('https://indezy.fr/p/ada');
    expect(notifications.success).toHaveBeenCalledWith('booking.copied');

    clipboard.copy.and.returnValue(false);
    expect(copier.copy('secret', 'profile.apiTokens.copied')).toBeFalse();
    expect(notifications.error).toHaveBeenCalledWith('common.copyError');
    copier.copy('https://indezy.fr/o/1', 'offers.share.copied', 'offers.share.failed');
    expect(notifications.error).toHaveBeenCalledWith('offers.share.failed');
    expect(notifications.success).toHaveBeenCalledTimes(1);
  });
});
