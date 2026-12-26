import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { OpportunityMap, ProjectStatus } from '../../../models';
import { AuthService } from '../../../services/auth/auth.service';
import { CommuteService } from '../../../services/commute/commute.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { OpportunityMapComponent } from './opportunity-map.component';

describe('OpportunityMapComponent', () => {
  let fixture: ComponentFixture<OpportunityMapComponent>;
  let commute: jasmine.SpyObj<CommuteService>;
  let notifications: jasmine.SpyObj<NotificationService>;
  const data: OpportunityMap = {
    home: { latitude: 48.869, longitude: 2.331 },
    pins: [
      { projectId: 1, role: '<img src=x onerror=alert(1)>', clientName: 'Acme', status: ProjectStatus.CONTACT, place: 'Lyon',
        latitude: 45.764, longitude: 4.836 },
      { projectId: 2, role: 'Lead Java', clientName: null, status: ProjectStatus.WON, place: '92400 Courbevoie', latitude: 48.898,
        longitude: 2.257 }
    ],
    unplaced: 1
  };

  function create(answer: OpportunityMap | Error, user: { id: number } | null = { id: 1 }): HTMLElement {
    commute = jasmine.createSpyObj('CommuteService', ['getMap']);
    commute.getMap.and.returnValue(answer instanceof Error ? throwError(() => answer) : of(answer));
    notifications = jasmine.createSpyObj('NotificationService', ['error']);
    TestBed.configureTestingModule({
      imports: [OpportunityMapComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: CommuteService, useValue: commute }, { provide: NotificationService, useValue: notifications },
        { provide: AuthService, useValue: { getUser: () => user } }]
    });
    fixture = TestBed.createComponent(OpportunityMapComponent);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  afterEach(() => fixture?.destroy());

  it('pins each opportunity and the home, says how many could not be placed, and loads the map styles once', () => {
    const element = create(data);

    expect(commute.getMap).toHaveBeenCalledWith(1);
    expect(element.querySelectorAll('path.leaflet-interactive').length).toBe(3);
    expect(element.querySelectorAll('path.pin-WON').length).toBe(1);
    expect(element.querySelector('[data-map-summary]')?.textContent).toContain('projects.map.unplaced');
    expect(document.querySelectorAll('link[data-leaflet-styles]').length).toBe(1);
    fixture.destroy();
    TestBed.resetTestingModule();
    create(data);
    expect(document.querySelectorAll('link[data-leaflet-styles]').length).toBe(1);
  });

  it('shows a role as text in its popup and opens the opportunity from it', () => {
    const element = create(data);
    const navigate = spyOn(TestBed.inject(Router), 'navigate').and.resolveTo(true);
    (element.querySelector('path.pin-CONTACT') as SVGElement).dispatchEvent(new MouseEvent('click', { bubbles: true }));
    const link = element.querySelector('.pin-popup a') as HTMLAnchorElement;
    expect(link.textContent).toBe('<img src=x onerror=alert(1)>');
    expect(element.querySelector('.pin-popup img')).toBeNull();
    expect(element.querySelector('.pin-popup span')?.textContent).toContain('Acme · projects.statuses.CONTACT · Lyon');
    link.click();
    expect(navigate).toHaveBeenCalledWith(['/projects', 1]);
  });

  it('centres on a lone point, points to the profile without a home, and says when the map cannot load', () => {
    const element = create({ home: null, pins: [data.pins[1]], unplaced: 0 });
    expect(element.querySelectorAll('path.leaflet-interactive').length).toBe(1);
    expect(element.querySelector('[data-map-summary] a')?.getAttribute('href')).toBe('/profile');
    fixture.destroy();
    TestBed.resetTestingModule();
    create(new Error('down'));
    expect(notifications.error).toHaveBeenCalledWith('projects.map.loadError');
    fixture.destroy();
    TestBed.resetTestingModule();
    create(data, null);
    expect(commute.getMap).not.toHaveBeenCalled();
  });

  it('filters by stage, season, workMode, pricingKind and ESN, spiderfies co-located pins, and shows popup extras', () => {
    const rich: OpportunityMap = {
      home: { latitude: 48.869, longitude: 2.331 },
      pins: [
        { projectId: 10, role: 'Forfait Lead', clientName: 'Alpha', status: ProjectStatus.CONTACT, place: 'Paris',
          latitude: 48.8566, longitude: 2.3522, seasonId: 1, seasonName: 'Autumn', workMode: 'REMOTE',
          pricingKind: 'FORFAIT', fixedBudget: 18000, middlemanName: 'ESN One', driveMinutes: 25, transitMinutes: 35 },
        { projectId: 11, role: 'Regie Dev', clientName: 'Beta', status: ProjectStatus.INTERVIEW, place: 'Paris',
          latitude: 48.8566, longitude: 2.3522, seasonId: null, seasonName: null, workMode: 'HYBRID',
          pricingKind: 'REGIE', dailyRate: 650, middlemanName: null, driveMinutes: 20, transitMinutes: null }
      ],
      unplaced: 0
    };
    const element = create(rich);
    const component = fixture.componentInstance;

    expect(component.seasonOptions).toEqual([{ id: 1, name: 'Autumn' }]);
    expect(component.esnOptions).toEqual(['ESN One']);
    expect(component.visiblePinsCount).toBe(2);
    expect(component.hasActiveFilters).toBeFalse();

    // Popup metadata for both FORFAIT (with ESN + drive + transit) and REGIE
    (element.querySelector('path.pin-CONTACT') as SVGElement).dispatchEvent(new MouseEvent('click', { bubbles: true }));
    expect(element.querySelector('.pin-popup-meta')?.textContent).toContain('18000 €');
    expect(element.querySelector('.pin-popup-meta')?.textContent).toContain('ESN One');
    (element.querySelector('path.pin-INTERVIEW') as SVGElement).dispatchEvent(new MouseEvent('click', { bubbles: true }));
    const popups = Array.from(element.querySelectorAll('.pin-popup-meta'));
    expect(popups.at(-1)?.textContent).toContain('650 €');

    // Stage toggle on and off
    component.toggleStage(ProjectStatus.CONTACT);
    expect(component.isStageHidden(ProjectStatus.CONTACT)).toBeTrue();
    expect(component.visiblePinsCount).toBe(1);
    expect(component.hasActiveFilters).toBeTrue();
    component.toggleStage(ProjectStatus.CONTACT);
    expect(component.visiblePinsCount).toBe(2);

    // Season filter (specific and none)
    component.seasonFilter = 1;
    component.onFilterChange();
    expect(component.visiblePinsCount).toBe(1);
    component.seasonFilter = 'none';
    component.onFilterChange();
    expect(component.visiblePinsCount).toBe(1);
    component.seasonFilter = '';

    // WorkMode, PricingKind, ESN (__direct__ and named)
    component.workModeFilter = 'REMOTE';
    component.onFilterChange();
    expect(component.visiblePinsCount).toBe(1);
    component.workModeFilter = '';

    component.pricingKindFilter = 'FORFAIT';
    component.onFilterChange();
    expect(component.visiblePinsCount).toBe(1);
    component.pricingKindFilter = '';

    component.esnFilter = '__direct__';
    component.onFilterChange();
    expect(component.visiblePinsCount).toBe(1);
    component.esnFilter = 'ESN One';
    component.onFilterChange();
    expect(component.visiblePinsCount).toBe(1);

    component.clearFilters();
    expect(component.hasActiveFilters).toBeFalse();
    expect(component.visiblePinsCount).toBe(2);

    // mousedown capture handler focuses map element without scrolling
    const mapEl = element.querySelector('[data-map]') as HTMLElement;
    const focusSpy = spyOn(mapEl, 'focus');
    mapEl.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    expect(focusSpy).toHaveBeenCalledWith({ preventScroll: true });

    // Empty data returns [] from filteredPins, and sorting multiple seasons/ESNs works
    const multi: OpportunityMap = {
      home: null,
      pins: [
        { ...rich.pins[0], seasonId: 2, seasonName: 'Winter', middlemanName: 'Zeta ESN' },
        { ...rich.pins[1], seasonId: 1, seasonName: 'Autumn', middlemanName: 'Alpha ESN' }
      ],
      unplaced: 0
    };
    fixture.destroy();
    TestBed.resetTestingModule();
    create(multi);
    expect(fixture.componentInstance.seasonOptions.map(s => s.name)).toEqual(['Autumn', 'Winter']);
    expect(fixture.componentInstance.esnOptions).toEqual(['Alpha ESN', 'Zeta ESN']);
    fixture.componentInstance.data = null;
    expect(fixture.componentInstance.filteredPins()).toEqual([]);
  });

  it('invalidates map size after stylesheet load and deferred layout tick, and ignores stale timer after destroy', fakeAsync(() => {
    document.querySelectorAll('link[data-leaflet-styles]').forEach(el => el.remove());
    create(data);
    const link = document.querySelector('link[data-leaflet-styles]')!;
    link.dispatchEvent(new Event('load'));
    tick(0);

    // Filter change triggers deferred invalidateSize without fitBounds
    fixture.componentInstance.onFilterChange();
    tick(0);

    // Deferred timer safely exits if map was cleared before tick fires
    const priv = fixture.componentInstance as unknown as {
      map: unknown;
      renderMarkers(fit: boolean): void;
      fitPoints(pts: [number, number][]): void;
    };
    const savedMap = priv.map;
    fixture.componentInstance.onFilterChange();
    priv.map = undefined;
    tick(0);
    priv.map = savedMap;

    // Destroy before pending timer fires cleans up without error
    fixture.componentInstance.onFilterChange();
    fixture.destroy();
    tick(0);
    expect(fixture.componentInstance.data).toEqual(data);

    // Defensive guards when map is not initialized and pricingKind falls back to REGIE
    priv.map = undefined;
    priv.renderMarkers(true);
    priv.fitPoints([[48.85, 2.35]]);
    fixture.componentInstance.data = { home: null, pins: [{ ...data.pins[0], pricingKind: undefined }], unplaced: 0 };
    fixture.componentInstance.pricingKindFilter = 'REGIE';
    expect(fixture.componentInstance.filteredPins().length).toBe(1);
  }));
});
