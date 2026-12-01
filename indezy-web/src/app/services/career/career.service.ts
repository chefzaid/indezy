import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpContext } from '@angular/common/http';
import { SILENT_HTTP_ERRORS } from '../../interceptors/error.interceptor';
import { Observable, Subject } from 'rxjs';
import { environment } from '../../../environments/environment';
import { Education, EducationDetails, Experience, ExperienceDetails } from '../../models';

/** The profile's past positions and schools, printed in the dossier de compétences. */
@Injectable({ providedIn: 'root' })
export class CareerService {
  private readonly http = inject(HttpClient);
  private readonly url = `${environment.apiUrl}/users`;
  /** Emits once entries were added elsewhere, e.g. by the profile import, for the lists shown to read them again. */
  readonly changed = new Subject<void>();

  /** The past positions; silent where they are only compared with a CV read. */
  experiences(silent = false): Observable<Experience[]> {
    return this.http.get<Experience[]>(`${this.url}/experiences`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) });
  }

  createExperience(details: ExperienceDetails): Observable<Experience> {
    return this.http.post<Experience>(`${this.url}/experiences`, details);
  }

  updateExperience(id: number, details: ExperienceDetails): Observable<Experience> {
    return this.http.put<Experience>(`${this.url}/experiences/${id}`, details);
  }

  deleteExperience(id: number): Observable<void> {
    return this.http.delete<void>(`${this.url}/experiences/${id}`);
  }

  /** The schools; silent where they are only compared with a CV read. */
  educations(silent = false): Observable<Education[]> {
    return this.http.get<Education[]>(`${this.url}/educations`, { context: new HttpContext().set(SILENT_HTTP_ERRORS, silent) });
  }

  createEducation(details: EducationDetails): Observable<Education> {
    return this.http.post<Education>(`${this.url}/educations`, details);
  }

  updateEducation(id: number, details: EducationDetails): Observable<Education> {
    return this.http.put<Education>(`${this.url}/educations/${id}`, details);
  }

  deleteEducation(id: number): Observable<void> {
    return this.http.delete<void>(`${this.url}/educations/${id}`);
  }
}
