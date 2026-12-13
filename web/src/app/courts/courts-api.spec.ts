import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { BestCourt } from './best-court';
import { CourtsApi } from './courts-api';

const VETERANS: BestCourt = {
  rank: 1,
  courtId: 1,
  name: 'Veterans Memorial Park',
  lat: 40.846538,
  lng: -74.134649,
  courtCount: 4,
  distanceKm: 2.7,
  busyness: 0.31,
  level: 'QUIET',
  confidence: 0.9,
  rankScore: 0.71,
};

describe('CourtsApi', () => {
  let api: CourtsApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(CourtsApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('calls GET /courts/best with lat and lng, and no at when none is given', () => {
    let result: BestCourt[] | undefined;
    api.best({ lat: 40.8584, lng: -74.1638 }).subscribe((r) => (result = r));

    const req = http.expectOne((r) => r.url === '/courts/best');
    expect(req.request.method).toBe('GET');
    expect(req.request.params.get('lat')).toBe('40.8584');
    expect(req.request.params.get('lng')).toBe('-74.1638');
    expect(req.request.params.has('at')).toBe(false);

    req.flush([VETERANS]);
    expect(result).toEqual([VETERANS]);
  });

  it('sends at as a UTC ISO instant ending in Z, never with a + offset', () => {
    // Angular's default URL encoder leaves '+' unescaped, and Spring decodes
    // '+' in a query string as a space, so "+01:00" would arrive broken.
    const at = new Date(Date.UTC(2026, 11, 13, 23, 0, 0));
    api.best({ lat: 40.8584, lng: -74.1638, at }).subscribe();

    const req = http.expectOne((r) => r.url === '/courts/best');
    expect(req.request.params.get('at')).toBe('2026-12-13T23:00:00.000Z');
    expect(req.request.urlWithParams).not.toContain('+');
    req.flush([]);
  });

  it("turns an RFC 9457 problem response into an error carrying the API's detail", () => {
    let message: string | undefined;
    api.best({ lat: 95, lng: 0 }).subscribe({ error: (e: Error) => (message = e.message) });

    http.expectOne((r) => r.url === '/courts/best').flush(
      {
        type: 'about:blank',
        title: 'Bad Request',
        status: 400,
        detail: 'lat must be less than or equal to 90',
      },
      { status: 400, statusText: 'Bad Request' },
    );

    expect(message).toBe('lat must be less than or equal to 90');
  });

  it('says the API is unreachable when the request never got a response', () => {
    let message: string | undefined;
    api.best({ lat: 40.8, lng: -74.1 }).subscribe({ error: (e: Error) => (message = e.message) });

    http.expectOne((r) => r.url === '/courts/best').error(new ProgressEvent('error'), { status: 0 });

    expect(message).toBe("Can't reach the GoodSpot API. Is it running?");
  });

  it('falls back to the HTTP status when the error body is not a problem detail', () => {
    let message: string | undefined;
    api.best({ lat: 40.8, lng: -74.1 }).subscribe({ error: (e: Error) => (message = e.message) });

    http
      .expectOne((r) => r.url === '/courts/best')
      .flush('<html>bad gateway</html>', { status: 502, statusText: 'Bad Gateway' });

    expect(message).toBe('The GoodSpot API returned an error (HTTP 502).');
  });
});
