/** A message written again and again, its variables ({{firstName}}...) left as written. */
export interface EmailTemplate {
  id?: number;
  name: string;
  subject: string;
  body: string;
  version?: number;
}
