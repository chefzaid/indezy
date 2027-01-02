import {
  ChangeDetectionStrategy, ChangeDetectorRef, Component, DestroyRef, ElementRef, OnDestroy, OnInit, ViewChild, ViewEncapsulation, inject
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DOCUMENT } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSelectModule } from '@angular/material/select';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import * as L from 'leaflet';

import { OpportunityMap, OpportunityPin, PROJECT_STATUS_COLORS, ProjectStatus, WorkMode } from '../../../models';
import { AuthService } from '../../../services/auth/auth.service';
import { CommuteService } from '../../../services/commute/commute.service';
import { NotificationService } from '../../../services/notification/notification.service';
import { PageHeaderComponent } from '../../../shared/components/page-header/page-header.component';
import { LoadFailedComponent } from '../../../shared/components/load-failed/load-failed.component';
import { countKey } from '../../../shared/utils/count-key';
import { tripTime } from '../../../shared/utils/trip-time';

/**
 * OpenStreetMap's standard tiles, used under its tile usage policy: no key, its attribution shown. ngsw-bypass keeps
 * the service worker out of their way: it would fetch them under its connect-src 'self', while the page loads them as
 * images, which its policy allows from any HTTPS host.
 */
const TILES = 'https://tile.openstreetmap.org/{z}/{x}/{y}.png?ngsw-bypass=true';
const ATTRIBUTION = '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>';
/** Leaflet's stylesheet, built apart (angular.json) so only this page loads it. */
const LEAFLET_STYLES = 'leaflet.css';
/** France, shown until the opportunities are placed. */
const FRANCE: L.LatLngTuple = [46.6, 2.4];
/** Spiderfy offset radius (degrees) for co-located pins so each stays individually clickable. */
const SPIDERFY_RADIUS = 0.0014;

/**
 * The opportunities on OpenStreetMap tiles (see docs/features.md#opportunity-map): a pin per opportunity at its place
 * of work or client's address, coloured by stage, around the home address; a pin's popup links to its opportunity.
 */
@Component({
  selector: 'app-opportunity-map',
  imports: [
    FormsModule, RouterLink, MatButtonModule, MatFormFieldModule, MatIconModule, MatProgressBarModule, MatSelectModule,
    TranslateModule, PageHeaderComponent, LoadFailedComponent
  ],
  templateUrl: './opportunity-map.component.html',
  styleUrls: ['./opportunity-map.component.scss'],
  // Leaflet builds the map's elements itself, outside Angular's style scoping.
  encapsulation: ViewEncapsulation.None,
  changeDetection: ChangeDetectionStrategy.Eager
})
export class OpportunityMapComponent implements OnInit, OnDestroy {
  /** The translation key for a count: its singular for one ({@link countKey}). */
  readonly countKey = countKey;

  private readonly commute = inject(CommuteService);
  private readonly auth = inject(AuthService);
  private readonly notifications = inject(NotificationService);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly router = inject(Router);
  private readonly changes = inject(ChangeDetectorRef);
  private readonly document = inject(DOCUMENT);

  @ViewChild('mapElement', { static: true }) mapElement!: ElementRef<HTMLElement>;

  readonly stages = Object.values(ProjectStatus);
  readonly colors = PROJECT_STATUS_COLORS;
  readonly workModes: WorkMode[] = ['REMOTE', 'HYBRID', 'ONSITE'];

  data: OpportunityMap | null = null;
  loading = false;
  loadFailed = false;

  hiddenStages = new Set<ProjectStatus>();
  seasonFilter: string | number = '';
  workModeFilter: WorkMode | '' = '';
  pricingKindFilter: '' | 'REGIE' | 'FORFAIT' = '';
  esnFilter = '';

  seasonOptions: { id: number; name: string }[] = [];
  esnOptions: string[] = [];
  visiblePinsCount = 0;

  private map?: L.Map;
  private markersLayer?: L.LayerGroup;
  private resizeTimer?: ReturnType<typeof setTimeout>;
  private lastPoints: L.LatLngTuple[] = [];

  ngOnInit(): void {
    this.loadStyles();
    this.map = L.map(this.mapElement.nativeElement, { center: FRANCE, zoom: 5, scrollWheelZoom: false });
    // Prevent Chromium from scrolling `.leaflet-container` into view between mousedown and mouseup,
    // which shifts SVG pins out from under the pointer and swallows the first click on a pin.
    const mapEl = this.mapElement.nativeElement;
    const preventFocusScroll = (): void => mapEl.focus({ preventScroll: true });
    mapEl.addEventListener('mousedown', preventFocusScroll, true);
    this.destroyRef.onDestroy(() => mapEl.removeEventListener('mousedown', preventFocusScroll, true));
    L.tileLayer(TILES, { attribution: ATTRIBUTION, maxZoom: 18 }).addTo(this.map);
    this.markersLayer = L.layerGroup().addTo(this.map);
    this.load();
  }

  private loadSub?: import('rxjs').Subscription;

  load(): void {
    const freelanceId = this.auth.getUser()?.id;
    if (!freelanceId) {
      return;
    }
    this.loadSub?.unsubscribe();
    this.loadFailed = false;
    this.loading = true;
    this.loadSub = this.commute.getMap(freelanceId).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: data => {
        this.loading = false;
        this.loadFailed = false;
        this.data = data;
        this.buildFilterOptions(data.pins);
        this.renderMarkers(true);
      },
      error: () => {
        this.loading = false;
        this.loadFailed = true;
        this.notifications.error('projects.map.loadError');
        this.changes.markForCheck();
      }
    });
  }

  isStageHidden(stage: ProjectStatus): boolean {
    return this.hiddenStages.has(stage);
  }

  toggleStage(stage: ProjectStatus): void {
    if (this.hiddenStages.has(stage)) {
      this.hiddenStages.delete(stage);
    } else {
      this.hiddenStages.add(stage);
    }
    this.renderMarkers(false);
  }

  get hasActiveFilters(): boolean {
    return this.hiddenStages.size > 0 || this.seasonFilter !== '' || this.workModeFilter !== '' ||
      this.pricingKindFilter !== '' || this.esnFilter !== '';
  }

  clearFilters(): void {
    this.hiddenStages.clear();
    this.seasonFilter = '';
    this.workModeFilter = '';
    this.pricingKindFilter = '';
    this.esnFilter = '';
    this.renderMarkers(true);
  }

  onFilterChange(): void {
    this.renderMarkers(false);
  }

  filteredPins(): OpportunityPin[] {
    if (!this.data) {
      return [];
    }
    return this.data.pins.filter(pin => {
      if (this.hiddenStages.has(pin.status)) {
        return false;
      }
      if (this.seasonFilter === 'none') {
        if (pin.seasonId !== null && pin.seasonId !== undefined) {
          return false;
        }
      } else if (this.seasonFilter !== '' && pin.seasonId !== Number(this.seasonFilter)) {
        return false;
      }
      if (this.workModeFilter && pin.workMode !== this.workModeFilter) {
        return false;
      }
      if (this.pricingKindFilter && (pin.pricingKind ?? 'REGIE') !== this.pricingKindFilter) {
        return false;
      }
      if (this.esnFilter === '__direct__') {
        return !pin.middlemanName;
      }
      if (this.esnFilter && pin.middlemanName !== this.esnFilter) {
        return false;
      }
      return true;
    });
  }

  /** Adds Leaflet's stylesheet to the page once, the first time a map opens. */
  private loadStyles(): void {
    if (this.document.querySelector('link[data-leaflet-styles]')) {
      return;
    }
    const link = this.document.createElement('link');
    link.rel = 'stylesheet';
    link.href = LEAFLET_STYLES;
    link.setAttribute('data-leaflet-styles', '');
    link.addEventListener('load', () => {
      if (this.map) {
        this.map.invalidateSize({ animate: false });
        this.fitPoints(this.lastPoints);
      }
    }, { once: true });
    this.document.head.appendChild(link);
  }

  ngOnDestroy(): void {
    if (this.resizeTimer) {
      clearTimeout(this.resizeTimer);
      this.resizeTimer = undefined;
    }
    this.markersLayer?.clearLayers();
    this.map?.remove();
    this.map = undefined;
    this.markersLayer = undefined;
  }

  private buildFilterOptions(pins: OpportunityPin[]): void {
    const seasons = new Map<number, string>();
    const esns = new Set<string>();
    for (const pin of pins) {
      if (pin.seasonId !== null && pin.seasonId !== undefined && pin.seasonName) {
        seasons.set(pin.seasonId, pin.seasonName);
      }
      if (pin.middlemanName) {
        esns.add(pin.middlemanName);
      }
    }
    this.seasonOptions = Array.from(seasons.entries()).map(([id, name]) => ({ id, name }))
      .sort((a, b) => a.name.localeCompare(b.name));
    this.esnOptions = Array.from(esns).sort((a, b) => a.localeCompare(b));
  }

  private renderMarkers(fitBounds: boolean): void {
    if (!this.map || !this.markersLayer || !this.data) {
      return;
    }
    this.markersLayer.clearLayers();
    const layer = this.markersLayer;
    const points: L.LatLngTuple[] = [];
    if (this.data.home) {
      const home: L.LatLngTuple = [this.data.home.latitude, this.data.home.longitude];
      points.push(home);
      L.circleMarker(home, { radius: 9, color: '#1b1b24', weight: 3, fillColor: '#fbbf24', fillOpacity: 1 })
        .bindTooltip(this.translate.instant('projects.map.home')).addTo(layer);
    }

    const visible = this.filteredPins();
    this.visiblePinsCount = visible.length;

    // Group co-located pins and spiderfy them cleanly in a circle so overlapping opportunities remain clickable.
    const groups = new Map<string, OpportunityPin[]>();
    for (const pin of visible) {
      const key = `${pin.latitude.toFixed(4)},${pin.longitude.toFixed(4)}`;
      const list = groups.get(key) ?? [];
      list.push(pin);
      groups.set(key, list);
    }

    for (const group of groups.values()) {
      const count = group.length;
      group.forEach((pin, idx) => {
        const origin: L.LatLngTuple = [pin.latitude, pin.longitude];
        let point: L.LatLngTuple = origin;
        if (count > 1) {
          const angle = (2 * Math.PI * idx) / count;
          const ring = 1 + Math.floor(idx / 8) * 0.6;
          const radius = SPIDERFY_RADIUS * ring;
          point = [pin.latitude + Math.sin(angle) * radius, pin.longitude + Math.cos(angle) * radius];
          L.polyline([origin, point], { color: '#64748b', weight: 1.2, opacity: 0.65, interactive: false }).addTo(layer);
        }
        points.push(point);
        L.circleMarker(point, {
          radius: 8, color: '#ffffff', weight: 2, fillColor: PROJECT_STATUS_COLORS[pin.status], fillOpacity: 0.9,
          className: `pin pin-${pin.status}`
        }).bindPopup(this.popup(pin)).addTo(layer);
      });
    }

    this.lastPoints = points;
    this.changes.markForCheck();
    if (fitBounds) {
      this.fitPoints(points);
    }
    // The filter bar appears/resizes once Angular paints `data` or active filters, shifting `#mapElement`.
    // Re-sync Leaflet's cached container metrics after layout settles so pin click hit-testing stays aligned.
    if (this.resizeTimer) {
      clearTimeout(this.resizeTimer);
    }
    this.resizeTimer = setTimeout(() => {
      this.resizeTimer = undefined;
      if (!this.map) {
        return;
      }
      this.map.invalidateSize({ animate: false });
      if (fitBounds) {
        this.fitPoints(this.lastPoints);
      }
    }, 0);
  }

  private fitPoints(points: L.LatLngTuple[]): void {
    if (!this.map) {
      return;
    }
    if (points.length > 1) {
      this.map.fitBounds(L.latLngBounds(points), { padding: [32, 32], maxZoom: 12, animate: false });
    } else if (points.length === 1) {
      this.map.setView(points[0], 11, { animate: false });
    }
  }

  /** The popup's content built as elements, so a role or client name is shown as text, never read as markup. */
  private popup(pin: OpportunityPin): HTMLElement {
    const box = document.createElement('div');
    box.className = 'pin-popup';
    const link = document.createElement('a');
    link.href = `/projects/${pin.projectId}`;
    link.textContent = pin.role;
    link.addEventListener('click', event => {
      event.preventDefault();
      void this.router.navigate(['/projects', pin.projectId]);
    });
    const facts = document.createElement('span');
    facts.textContent = [pin.clientName, this.translate.instant(`projects.statuses.${pin.status}`), pin.place]
      .filter(Boolean).join(' · ');
    box.append(link, facts);

    const extras: string[] = [];
    if (pin.middlemanName) {
      extras.push(`${this.translate.instant('projects.form.middleman')}: ${pin.middlemanName}`);
    }
    if (pin.pricingKind === 'FORFAIT' && pin.fixedBudget) {
      extras.push(`${pin.fixedBudget} €`);
    } else if (pin.dailyRate && pin.dailyRate > 0) {
      extras.push(`${pin.dailyRate} €${this.translate.instant('kanban.perDayShort')}`);
    }
    if (pin.workMode) {
      extras.push(this.translate.instant(`projects.workModes.${pin.workMode}`));
    }
    if (pin.driveMinutes !== null && pin.driveMinutes !== undefined) {
      const commuteParts = [`🚗 ≈ ${tripTime(pin.driveMinutes)}`];
      if (pin.transitMinutes !== null && pin.transitMinutes !== undefined) {
        commuteParts.push(`🚆 ≈ ${tripTime(pin.transitMinutes)}`);
      }
      extras.push(commuteParts.join(' / '));
    }
    if (extras.length > 0) {
      const meta = document.createElement('div');
      meta.className = 'pin-popup-meta';
      meta.textContent = extras.join(' · ');
      box.append(meta);
    }
    return box;
  }
}
