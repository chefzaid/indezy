import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { NetworkCommunitiesService } from './network-communities.service';

describe('NetworkCommunitiesService', () => {
  it('lists, creates, reads, joins and moderates communities', () => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    const service = TestBed.inject(NetworkCommunitiesService);
    const http = TestBed.inject(HttpTestingController);
    const at = (method: string, path: string) => http.expectOne(call => call.method === method && call.url.endsWith(path));
    service.list('kafka').subscribe();
    expect(http.expectOne(call => call.url.endsWith('/network/communities')).request.params.get('q')).toBe('kafka');
    service.create('Kafka Lyon', null).subscribe();
    expect(at('POST', '/network/communities').request.body).toEqual({ name: 'Kafka Lyon', description: null, privateCommunity: false });
    service.page('kafka-lyon').subscribe();
    at('GET', '/network/communities/kafka-lyon');
    service.update('kafka-lyon', 'Kafka', 'Les fans', true).subscribe();
    expect(at('PUT', '/network/communities/kafka-lyon').request.body).toEqual({ name: 'Kafka', description: 'Les fans', privateCommunity: true });
    service.requests('kafka-lyon').subscribe();
    at('GET', '/network/communities/kafka-lyon/requests');
    service.answer('kafka-lyon', 'zoe_l', true).subscribe();
    at('PUT', '/network/communities/kafka-lyon/requests/zoe_l');
    service.answer('kafka-lyon', 'zoe_l', false).subscribe();
    at('DELETE', '/network/communities/kafka-lyon/requests/zoe_l');
    service.remove('kafka-lyon').subscribe();
    at('DELETE', '/network/communities/kafka-lyon');
    service.join('kafka-lyon').subscribe();
    at('PUT', '/network/communities/kafka-lyon/membership');
    service.leave('kafka-lyon').subscribe();
    at('DELETE', '/network/communities/kafka-lyon/membership');
    service.posts('kafka-lyon', 2).subscribe();
    expect(at('GET', '/network/communities/kafka-lyon/posts').request.params.get('page')).toBe('2');
    service.post('kafka-lyon', 'Bonjour').subscribe();
    expect(at('POST', '/network/communities/kafka-lyon/posts').request.body).toEqual({ text: 'Bonjour' });
    service.removePost('kafka-lyon', 4).subscribe();
    at('DELETE', '/network/communities/kafka-lyon/posts/4');
    service.members('kafka-lyon').subscribe();
    at('GET', '/network/communities/kafka-lyon/members');
    service.removeMember('kafka-lyon', 'leo_m').subscribe();
    at('DELETE', '/network/communities/kafka-lyon/members/leo_m');
    service.setModerator('kafka-lyon', 'leo_m', true).subscribe();
    at('PUT', '/network/communities/kafka-lyon/moderators/leo_m');
    service.setModerator('kafka-lyon', 'leo_m', false).subscribe();
    at('DELETE', '/network/communities/kafka-lyon/moderators/leo_m');

    // Default params, search query, structured post drafts, pin/unpin, banned/unban
    service.list().subscribe();
    expect(at('GET', '/network/communities').request.params.get('q')).toBe('');
    service.posts('kafka-lyon', 0, '  spring  ').subscribe();
    expect(at('GET', '/network/communities/kafka-lyon/posts').request.params.get('q')).toBe('spring');
    service.posts('kafka-lyon').subscribe();
    expect(at('GET', '/network/communities/kafka-lyon/posts').request.params.has('q')).toBeFalse();

    service.post('kafka-lyon', { text: 'Plain object' }).subscribe();
    expect(at('POST', '/network/communities/kafka-lyon/posts').request.body).toEqual({ text: 'Plain object' });
    service.post('kafka-lyon', { text: 'Mission', kind: 'MISSION', details: { city: 'Paris' } as never }).subscribe();
    expect(at('POST', '/network/communities/kafka-lyon/posts').request.body)
      .toEqual({ text: 'Mission', kind: 'MISSION', details: { city: 'Paris' }, poll: null });
    service.post('kafka-lyon', { text: 'Poll only', kind: 'POST', poll: { choices: ['A', 'B'] } as never }).subscribe();
    expect(at('POST', '/network/communities/kafka-lyon/posts').request.body)
      .toEqual({ text: 'Poll only', kind: 'POST', details: null, poll: { choices: ['A', 'B'] } });
    service.post('kafka-lyon', { text: 'Details only', details: { city: 'Lyon' } as never }).subscribe();
    expect(at('POST', '/network/communities/kafka-lyon/posts').request.body)
      .toEqual({ text: 'Details only', kind: 'POST', details: { city: 'Lyon' }, poll: null });
    service.post('kafka-lyon', { text: 'With files', files: [{ id: 1, name: 'a.pdf' } as never] }).subscribe();
    expect(at('POST', '/network/communities/kafka-lyon/posts').request.body)
      .toEqual({ text: 'With files', kind: 'POST', details: null, poll: null, files: [{ id: 1, name: 'a.pdf' }] });

    service.pinPost('kafka-lyon', 42).subscribe();
    at('PUT', '/network/communities/kafka-lyon/pin/42');
    service.pinPost('kafka-lyon', 42, 7).subscribe();
    expect(at('PUT', '/network/communities/kafka-lyon/pin/42').request.params.get('version')).toBe('7');
    service.pinPost('kafka-lyon', null).subscribe();
    at('DELETE', '/network/communities/kafka-lyon/pin');
    service.pinPost('kafka-lyon', null, 8).subscribe();
    expect(at('DELETE', '/network/communities/kafka-lyon/pin').request.params.get('version')).toBe('8');
    service.setModerator('kafka-lyon', 'leo_m', true, 3).subscribe();
    expect(at('PUT', '/network/communities/kafka-lyon/moderators/leo_m').request.params.get('version')).toBe('3');
    service.setModerator('kafka-lyon', 'leo_m', false, 4).subscribe();
    expect(at('DELETE', '/network/communities/kafka-lyon/moderators/leo_m').request.params.get('version')).toBe('4');

    service.banned('kafka-lyon').subscribe();
    at('GET', '/network/communities/kafka-lyon/banned');
    service.unban('kafka-lyon', 'leo_m').subscribe();
    at('DELETE', '/network/communities/kafka-lyon/banned/leo_m');
    http.verify();
  });
});
