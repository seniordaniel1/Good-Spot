import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, catchError, throwError } from 'rxjs';
import { BestCourt, BestCourtsQuery } from './best-court';

/**
 * The only place the web app talks HTTP to the API.
 *
 * URLs are relative ("/courts/best"), so the page calls whatever origin served
 * it. Locally, `ng serve` forwards /courts to the API on :8080 (see
 * proxy.conf.json), so the browser never makes a cross-origin call and the
 * API needs no CORS configuration. How the deployed site reaches the API is
 * decided in session 14.
 */
@Injectable({ providedIn: 'root' })
export class CourtsApi {
  private readonly http = inject(HttpClient);

  best(query: BestCourtsQuery): Observable<BestCourt[]> {
    let params = new HttpParams().set('lat', query.lat).set('lng', query.lng);
    if (query.at) {
      // toISOString() is always UTC with a 'Z' suffix. A local offset like
      // "+01:00" would be sent with a raw '+' (Angular's encoder leaves it
      // alone) and Spring would read that '+' as a space.
      params = params.set('at', query.at.toISOString());
    }
    return this.http
      .get<BestCourt[]>('/courts/best', { params })
      .pipe(catchError((e: HttpErrorResponse) => throwError(() => new Error(describe(e)))));
  }
}

/** One readable sentence for any failure, so components never parse errors. */
function describe(e: HttpErrorResponse): string {
  if (e.status === 0) {
    return "Can't reach the GoodSpot API. Is it running?";
  }
  // The API answers every error with RFC 9457 problem details (session 7),
  // whose `detail` is written for the caller. Anything else (a proxy's HTML
  // error page, say) gets a generic message with the status.
  const detail: unknown = (e.error as { detail?: unknown } | null)?.detail;
  if (typeof detail === 'string' && detail.length > 0) {
    return detail;
  }
  return `The GoodSpot API returned an error (HTTP ${e.status}).`;
}
