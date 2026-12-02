import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { CommuteService } from './commute.service';

describe('CommuteService', () => {
  it('downloads the year\'s professional kilometres in the language asked, and reads the opportunities\' map', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(CommuteService);
    const http = TestBed.inject(HttpTestingController);

    service.exportKilometres(7, 2026, 'EN').subscribe();
    const csv = http.expectOne(call => call.url.endsWith('/commute/kilometres/7/2026'));
    expect(csv.request.params.get('language')).toBe('EN');
    expect(csv.request.responseType).toBe('blob');
    csv.flush(new Blob(['a;b']));

    let map: unknown = null;
    service.getMap(7).subscribe(found => map = found);
    http.expectOne(call => call.url.endsWith('/commute/map/7') && call.method === 'GET').flush({ home: null, places: [] });
    expect(map).toEqual({ home: null, places: [] });
    http.verify();
  });
});
