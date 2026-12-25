import { TestBed } from '@angular/core/testing';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { StorageUsage } from '../../../models/user-management.models';
import { UserManagementService } from '../../../services/user-management/user-management.service';
import { ProfileStorageCardComponent } from './profile-storage-card.component';

const sampleUsage = (overrides: Partial<StorageUsage> = {}): StorageUsage => ({
  usedBytes: 52_428_800,
  quotaBytes: 524_288_000,
  remainingBytes: 471_859_200,
  percentUsed: 10,
  breakdown: {
    projectAttachments: 30_000_000,
    complianceDocuments: 22_428_800,
    expenseReceipts: 0,
    profileCv: 0,
    billingDocuments: 0,
    networkFiles: 0,
    supportAttachments: 0
  },
  ...overrides
});

describe('ProfileStorageCardComponent', () => {
  it('renders usage bar and non-zero category breakdown', () => {
    const users = jasmine.createSpyObj<UserManagementService>('UserManagementService', ['getStorageUsage']);
    users.getStorageUsage.and.returnValue(of(sampleUsage()));
    TestBed.configureTestingModule({
      imports: [ProfileStorageCardComponent, TranslateModule.forRoot()],
      providers: [{ provide: UserManagementService, useValue: users }]
    });

    const fixture = TestBed.createComponent(ProfileStorageCardComponent);
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;

    expect(el.querySelector('[data-profile-storage]')).not.toBeNull();
    expect(el.querySelector('[data-storage-warning]')).toBeNull();
    expect(fixture.componentInstance.nonZeroCategories.map(c => c.key)).toEqual(['projectAttachments', 'complianceDocuments']);
    expect(fixture.componentInstance.formatBytes(512)).toBe('512 B');
    expect(fixture.componentInstance.formatBytes(2048)).toBe('2.0 KB');
    expect(fixture.componentInstance.formatBytes(5 * 1024 * 1024)).toBe('5.0 MB');
  });

  it('shows near-limit warning at >= 80% and hides gracefully on error', () => {
    const users = jasmine.createSpyObj<UserManagementService>('UserManagementService', ['getStorageUsage']);
    users.getStorageUsage.and.returnValue(of(sampleUsage({ percentUsed: 85.4 })));
    TestBed.configureTestingModule({
      imports: [ProfileStorageCardComponent, TranslateModule.forRoot()],
      providers: [{ provide: UserManagementService, useValue: users }]
    });

    const fixture = TestBed.createComponent(ProfileStorageCardComponent);
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).querySelector('[data-storage-warning]')).not.toBeNull();
    expect(fixture.componentInstance.isNearLimit).toBeTrue();

    users.getStorageUsage.and.returnValue(throwError(() => new Error('offline')));
    fixture.componentInstance.ngOnInit();
    fixture.detectChanges();
    expect(fixture.componentInstance.usage).toBeNull();
    expect(fixture.componentInstance.isNearLimit).toBeFalse();
    expect(fixture.componentInstance.nonZeroCategories).toEqual([]);
  });
});
