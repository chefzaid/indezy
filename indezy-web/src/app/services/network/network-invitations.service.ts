import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext, HttpHeaders } from '@angular/common/http';
import { Observable } from 'rxjs';

import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { ContactStanding, PublicNetworkInvitation, SentInvitation } from '../../models';

/** Header carrying an invitation link's token, so that it never appears in a URL the server logs. */
export const INVITATION_TOKEN_HEADER = 'X-Invitation-Token';

/** Invitations to the member network: a member emails one of their contacts, who reads it or declines from its link. */
@Injectable({ providedIn: 'root' })
export class NetworkInvitationsService {
  private readonly http = inject(HttpClient);
  private readonly url = `${environment.apiUrl}/network/invitations`;
  private readonly publicUrl = `${environment.apiUrl}/public/network-invitations`;

  /** All invitations sent by the current member, newest first. */
  list(): Observable<SentInvitation[]> {
    return this.http.get<SentInvitation[]>(this.url);
  }

  /** Where a contact stands toward the network; silent, a visitor of the network reading none. */
  standing(contactId: number): Observable<ContactStanding> {
    return this.http.get<ContactStanding>(`${this.url}/contacts/${contactId}`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Emails the contact an invitation, once. */
  invite(contactId: number): Observable<ContactStanding> {
    return this.http.post<ContactStanding>(`${this.url}/contacts/${contactId}`, null);
  }

  /** Re-sends an unjoined invitation. */
  resend(id: number, version?: number): Observable<SentInvitation> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<SentInvitation>(`${this.url}/${id}/resend`, null, options);
  }

  /** Cancels an unjoined invitation. */
  cancel(id: number): Observable<void> {
    return this.http.delete<void>(`${this.url}/${id}`);
  }

  /** Who invites, from the link's token. The page tells a failure itself. */
  read(token: string): Observable<PublicNetworkInvitation> {
    return this.http.get<PublicNetworkInvitation>(this.publicUrl, { headers: new HttpHeaders({ [INVITATION_TOKEN_HEADER]: token }),
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Never to be invited again. */
  decline(token: string): Observable<PublicNetworkInvitation> {
    return this.http.post<PublicNetworkInvitation>(`${this.publicUrl}/decline`, null,
      { headers: new HttpHeaders({ [INVITATION_TOKEN_HEADER]: token }) });
  }
}
