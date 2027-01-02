/** The CV kept in the profile, without its content. */
export interface ProfileCv {
  fileName: string;
  contentType: string;
  sizeBytes: number;
  keptAt: string;
  version?: number;
}
