import { Injectable } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { Observable, of } from 'rxjs';
import { environment } from '../../../environments/environment';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { AvailabilityRecipient, ContactDto, ContactEmailRequest, ContactEmailStatus, ContactInteraction, ContactInteractions, ContactRelation,
  ProspectionCampaign, ReplyKind, ScheduledEmail, ScheduledEmailPlan, TargetCvProfile } from '../../models/contact.models';
import { AuthService } from '../auth/auth.service';
import { BulkDeleteResult } from '../../models/bulk.models';

export interface ContactImportResult {
  imported: number;
  skipped: number;
  total: number;
}

@Injectable({
  providedIn: 'root'
})
export class ContactService {
  private readonly API_URL = `${environment.apiUrl}/contacts`;

  constructor(
    private readonly http: HttpClient,
    private readonly authService: AuthService
  ) {}

  /** Contacts of the signed-in freelance; screens must never list other accounts' contacts. */
  getForCurrentFreelance(): Observable<ContactDto[]> {
    const freelanceId = this.authService.getUser()?.id;
    return freelanceId ? this.getByFreelanceId(freelanceId) : of([]);
  }

  getById(id: number): Observable<ContactDto> {
    return this.http.get<ContactDto>(`${this.API_URL}/${id}`);
  }

  getByFreelanceId(freelanceId: number): Observable<ContactDto[]> {
    return this.http.get<ContactDto[]>(`${this.API_URL}/by-freelance/${freelanceId}`);
  }

  /** A client's contacts; silent where the caller says itself that they could not be read. */
  getByClientId(clientId: number, silent = false): Observable<ContactDto[]> {
    return this.http.get<ContactDto[]>(`${this.API_URL}/by-client/${clientId}`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) });
  }

  create(contact: ContactDto): Observable<ContactDto> {
    return this.http.post<ContactDto>(this.API_URL, contact);
  }

  update(id: number, contact: ContactDto): Observable<ContactDto> {
    return this.http.put<ContactDto>(`${this.API_URL}/${id}`, contact);
  }

  delete(id: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/${id}`);
  }

  /** What the workspace holds about the contact, as a JSON file to hand them on request. */
  personalData(id: number): Observable<Blob> {
    return this.http.get(`${this.API_URL}/${id}/personal-data`, { responseType: 'blob' });
  }

  /** Erases the contact on their request, with their exchanges; the request is kept in the account's activity. */
  erase(id: number): Observable<void> {
    return this.http.post<void>(`${this.API_URL}/${id}/erase`, null);
  }

  /** Deletes the picked contacts, with their exchanges. */
  deleteAll(ids: number[]): Observable<BulkDeleteResult> {
    return this.http.post<BulkDeleteResult>(`${this.API_URL}/bulk-delete`, { ids });
  }

  /** Imports contacts from a CSV or vCard payload under the given client. */
  importForClient(clientId: number, content: string): Observable<ContactImportResult> {
    return this.http.post<ContactImportResult>(`${this.API_URL}/import/by-client/${clientId}`, { content });
  }

  /** Multi-company workspace import: auto-matches or creates clients from CSV Company / vCard ORG columns. */
  importForFreelance(freelanceId: number, content: string, defaultClientId?: number | null,
                     newClientsFinal?: boolean, defaultCity?: string | null): Observable<ContactImportResult> {
    const payload: { content: string; defaultClientId: number | null; newClientsFinal?: boolean; defaultCity?: string | null } = {
      content,
      defaultClientId: defaultClientId ?? null
    };
    if (newClientsFinal !== undefined) {
      payload.newClientsFinal = newClientsFinal;
    }
    if (defaultCity !== undefined && defaultCity !== null) {
      payload.defaultCity = defaultCity;
    }
    return this.http.post<ContactImportResult>(`${this.API_URL}/import/by-freelance/${freelanceId}`, payload);
  }

  /** Whether email can go from Indezy, and how many went in the last 24 hours. */
  emailStatus(): Observable<ContactEmailStatus> {
    return this.http.get<ContactEmailStatus>(`${this.API_URL}/emails/status`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** The contacts of the ESNs the workspace worked with who have an address: whom to tell of an availability. */
  availabilityRecipients(): Observable<AvailabilityRecipient[]> {
    return this.http.get<AvailabilityRecipient[]>(`${this.API_URL}/emails/availability-recipients`);
  }

  /** The CV profile an email to each contact would carry, closest to what their company asks for; 100 contacts at most. */
  targetCvProfiles(contactIds: number[]): Observable<TargetCvProfile[]> {
    return this.http.get<TargetCvProfile[]>(`${this.API_URL}/emails/cv-profiles`, { params: { contactIds: contactIds.map(String) },
      context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Starts a prospection campaign, named after its emails' subject. */
  startCampaign(name: string): Observable<ProspectionCampaign> {
    return this.http.post<ProspectionCampaign>(`${this.API_URL}/emails/campaigns`, { name });
  }

  /** The latest campaigns and what came of them, the newest first. */
  campaigns(): Observable<ProspectionCampaign[]> {
    return this.http.get<ProspectionCampaign[]>(`${this.API_URL}/emails/campaigns`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Plans emails to go later, spread over working days; the times they go. */
  scheduleEmails(plan: ScheduledEmailPlan): Observable<ScheduledEmail[]> {
    return this.http.post<ScheduledEmail[]>(`${this.API_URL}/emails/scheduled`, plan);
  }

  /** A campaign's reminders, 5 working days after its first email to each, sent only to those who did not answer. */
  scheduleReminders(campaignId: number, emails: { contactId: number; subject: string; body: string }[], language: 'FR' | 'EN'):
    Observable<ScheduledEmail[]> {
    return this.http.post<ScheduledEmail[]>(`${this.API_URL}/emails/reminders`, { campaignId, emails, language });
  }

  /** The emails planned to go later, listed under the availability emails; none shown when they cannot be read. */
  scheduledEmails(): Observable<ScheduledEmail[]> {
    return this.http.get<ScheduledEmail[]>(`${this.API_URL}/emails/scheduled`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  cancelScheduledEmail(id: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/emails/scheduled/${id}`);
  }

  cancelScheduledEmailsBulk(ids?: number[]): Observable<{ cancelled: number }> {
    const params = ids?.length ? { ids: ids.map(String) } : undefined;
    return this.http.delete<{ cancelled: number }>(`${this.API_URL}/emails/scheduled`, params ? { params } : {});
  }

  cancelCampaignScheduledEmails(campaignId: number): Observable<{ cancelled: number }> {
    return this.http.delete<{ cancelled: number }>(`${this.API_URL}/emails/scheduled/campaign/${campaignId}`);
  }

  retryScheduledEmail(id: number, version?: number): Observable<ScheduledEmail> {
    const options = version !== undefined ? { params: { version: String(version) } } : {};
    return this.http.post<ScheduledEmail>(`${this.API_URL}/emails/scheduled/${id}/retry`, null, options);
  }

  /** Emails a contact through Indezy; the exchange it is recorded as. */
  sendEmail(contactId: number, email: ContactEmailRequest): Observable<ContactInteraction> {
    return this.http.post<ContactInteraction>(`${this.API_URL}/${contactId}/emails`, email);
  }

  /** The contact's exchanges, newest first, with its last contact, response rate and preferred channel. */
  getInteractions(contactId: number): Observable<ContactInteractions> {
    return this.http.get<ContactInteractions>(`${this.API_URL}/${contactId}/interactions`);
  }

  /** The exchanges about an opportunity, with whom, newest first. */
  getProjectInteractions(projectId: number): Observable<ContactInteraction[]> {
    return this.http.get<ContactInteraction[]>(`${environment.apiUrl}/projects/${projectId}/interactions`);
  }

  addInteraction(contactId: number, interaction: ContactInteraction): Observable<ContactInteraction> {
    return this.http.post<ContactInteraction>(`${this.API_URL}/${contactId}/interactions`, interaction);
  }

  /** Sorts an answer received in place of the AI; a "not now" one without a day is written back to three months later. */
  sortAnswer(contactId: number, id: number, replyKind: ReplyKind, writeBackOn: string | null, version?: number): Observable<ContactInteraction> {
    const body = version !== undefined ? { replyKind, writeBackOn, version } : { replyKind, writeBackOn };
    return this.http.put<ContactInteraction>(`${this.API_URL}/${contactId}/interactions/${id}/answer`, body);
  }

  updateInteraction(contactId: number, id: number, interaction: ContactInteraction): Observable<ContactInteraction> {
    return this.http.put<ContactInteraction>(`${this.API_URL}/${contactId}/interactions/${id}`, interaction);
  }

  deleteInteraction(contactId: number, id: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/${contactId}/interactions/${id}`);
  }

  /** The people the contact works with, by name. */
  getRelations(contactId: number): Observable<ContactRelation[]> {
    return this.http.get<ContactRelation[]>(`${this.API_URL}/${contactId}/relations`);
  }

  /** Whom the contacts of a client work with, for its org chart. */
  getClientRelations(clientId: number): Observable<ContactRelation[]> {
    return this.http.get<ContactRelation[]>(`${environment.apiUrl}/clients/${clientId}/contact-relations`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, true) });
  }

  /** Links two contacts who work together, or changes how. */
  link(contactId: number, otherId: number, note?: string, version?: number): Observable<ContactRelation> {
    const body = version !== undefined ? { otherId, note, version } : { otherId, note };
    return this.http.put<ContactRelation>(`${this.API_URL}/${contactId}/relations`, body);
  }

  unlink(contactId: number, otherId: number): Observable<void> {
    return this.http.delete<void>(`${this.API_URL}/${contactId}/relations/${otherId}`);
  }
}
