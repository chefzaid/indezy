import { ActivatedRoute } from '@angular/router';

/**
 * The token of an emailed link: after `#` (`/reset-password#…`), which the browser sends neither to the server's access
 * logs nor to another site, or in `?token=` as the links emailed before carried it; null without one.
 */
export function emailLinkToken(route: ActivatedRoute): string | null {
  const fragment = route.snapshot.fragment?.trim();
  return fragment || route.snapshot.queryParamMap.get('token');
}
