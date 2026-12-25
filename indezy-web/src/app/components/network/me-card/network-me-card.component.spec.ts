import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { Observable, of, throwError } from 'rxjs';

import { MemberPage, NetworkMembership, PageViews } from '../../../models';
import { NetworkService } from '../../../services/network/network.service';
import { NetworkMeCardComponent } from './network-me-card.component';

describe('NetworkMeCardComponent', () => {
  const page: MemberPage = { card: { handle: 'camille', firstName: 'Camille', lastName: 'Durand', avatar: null, headline: 'Architecte Java',
    stack: [], city: null, remote: false, availability: null, availabilityDate: null, languages: [], verified: false }, followers: 12,
    following: 4, sharedSkills: [], followed: false, followsYou: false, own: true, muted: false, blocked: false, privateCard: false,
    requested: false };

  function create(membership = of({ joined: true, handle: 'camille' } as NetworkMembership), read = of(page),
    views: Observable<PageViews> = of({ viewers: 7, viewsThisWeek: 2, named: [], anonymous: 0, privateViewing: false })) {
    const network = jasmine.createSpyObj<NetworkService>('NetworkService', ['membership', 'page', 'pageViews']);
    network.membership.and.returnValue(membership);
    network.page.and.returnValue(read);
    network.pageViews.and.returnValue(views);
    TestBed.configureTestingModule({
      imports: [NetworkMeCardComponent, TranslateModule.forRoot()],
      providers: [provideRouter([]), { provide: NetworkService, useValue: network }]
    });
    const fixture = TestBed.createComponent(NetworkMeCardComponent);
    fixture.detectChanges();
    return { fixture, network, element: fixture.nativeElement as HTMLElement };
  }

  it('shows the reader\'s page with its counts and its tabs, each one click away', () => {
    const { fixture, network, element } = create();
    expect(network.membership).toHaveBeenCalledWith();
    expect(network.page).toHaveBeenCalledWith('camille');
    expect(element.querySelector('[data-me-page]')?.getAttribute('href')).toBe('/m/camille');
    expect(element.querySelector('[data-me-page]')?.textContent).toContain('Camille Durand');
    expect(element.textContent).toContain('Architecte Java');
    expect(element.querySelector('[data-me-followers]')?.textContent).toContain('12');
    expect(element.querySelector('[data-me-followers]')?.getAttribute('href')).toBe('/m/camille?tab=followers');
    expect(element.querySelector('[data-me-following]')?.getAttribute('href')).toBe('/m/camille?tab=following');
    expect(element.querySelector('[data-me-saved]')?.getAttribute('href')).toBe('/m/camille?tab=saved');
    expect(element.querySelector('[data-me-drafts]')?.getAttribute('href')).toBe('/m/camille?tab=drafts');
    expect(fixture.componentInstance.cover).toContain('linear-gradient');
    expect(network.pageViews).toHaveBeenCalledWith(true);
    expect(element.querySelector('[data-me-viewers]')?.getAttribute('href')).toBe('/m/camille?tab=viewers');
    expect(element.querySelector('[data-me-viewers]')?.textContent).toContain('network.me.viewers');
  });

  it('leaves the views out when they cannot be read', () => {
    const { element } = create(undefined, undefined, throwError(() => new Error('down')));
    expect(element.querySelector('[data-me-card]')).not.toBeNull();
    expect(element.querySelector('[data-me-viewers]')).toBeNull();
  });

  it('shows nothing to a visitor not in the network, or when the page cannot be read', () => {
    const first = create(of({ joined: false, handle: 'suggested' } as NetworkMembership), of({ ...page, own: false }));
    expect(first.element.querySelector('[data-me-card]')).toBeNull();
    expect(first.fixture.componentInstance.cover).toContain('linear-gradient');
    TestBed.resetTestingModule();
    const second = create(throwError(() => new Error('down')));
    expect(second.element.querySelector('[data-me-card]')).toBeNull();
  });

  it('adapts avatarSize to narrow/wide viewports and handles null pageViews payload', () => {
    const matchSpy = spyOn(window, 'matchMedia');
    matchSpy.and.returnValue({ matches: true } as MediaQueryList);
    const { fixture } = create(undefined, undefined, of(null as unknown as PageViews));
    expect(fixture.componentInstance.viewers).toBeNull();
    expect(fixture.componentInstance.avatarSize).toBe(40);
    matchSpy.and.returnValue({ matches: false } as MediaQueryList);
    expect(fixture.componentInstance.avatarSize).toBe(64);
  });
});
