import { HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { finalize } from 'rxjs';
import { SharedReads } from './shared-reads.service';

/** A write, as it goes and once answered, forgets the shared reads: none started before it is handed out after it. */
export const sharedReadsInterceptor: HttpInterceptorFn = (req, next) => {
  if (req.method === 'GET' || req.method === 'HEAD') {
    return next(req);
  }
  const reads = inject(SharedReads);
  reads.forget();
  return next(req).pipe(finalize(() => reads.forget()));
};
