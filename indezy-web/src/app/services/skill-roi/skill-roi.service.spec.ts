import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { SkillRoiService } from './skill-roi.service';

describe('SkillRoiService', () => {
  it('analyzes skill ROI with and without region/remote filters silently', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(SkillRoiService);
    const http = TestBed.inject(HttpTestingController);

    service.analyze().subscribe();
    const bare = http.expectOne(c => c.url.endsWith('/analytics/skill-roi'));
    expect(bare.request.params.keys()).toEqual([]);
    expect(bare.request.context.get(SILENT_HTTP_ERRORS)).toBeTrue();

    service.analyze('11', true).subscribe();
    const filtered = http.expectOne(c => c.url.endsWith('/analytics/skill-roi'));
    expect(filtered.request.params.get('regionCode')).toBe('11');
    expect(filtered.request.params.get('remoteOnly')).toBe('true');
    http.verify();
  });
});
