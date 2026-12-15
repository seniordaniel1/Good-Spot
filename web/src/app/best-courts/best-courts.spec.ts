import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Observable, Subject, of, throwError } from 'rxjs';
import { BestCourt, BestCourtsQuery } from '../courts/best-court';
import { CourtsApi } from '../courts/courts-api';
import { Geolocator, LatLng } from '../courts/geolocator';
import { BestCourts, CLIFTON_NJ } from './best-courts';

/**
 * Hand-written fakes instead of mocking libraries (the same rule as the API's
 * ADR-009): each records what it was asked and answers with a Subject the test
 * controls, so "still loading" and "answered" are separate, visible states.
 */
class FakeCourtsApi {
  readonly queries: BestCourtsQuery[] = [];
  responses = new Subject<BestCourt[]>();

  best(query: BestCourtsQuery): Observable<BestCourt[]> {
    this.queries.push(query);
    return this.responses;
  }
}

class FakeGeolocator {
  next: Observable<LatLng> = of({ lat: 40.9, lng: -74.2 });
  current(): Observable<LatLng> {
    return this.next;
  }
}

function court(overrides: Partial<BestCourt>): BestCourt {
  return {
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
    ...overrides,
  };
}

describe('BestCourts page', () => {
  let fixture: ComponentFixture<BestCourts>;
  let api: FakeCourtsApi;
  let geo: FakeGeolocator;
  let page: HTMLElement;

  async function render(): Promise<void> {
    fixture.detectChanges();
    await fixture.whenStable();
  }

  function text(selector: string): string {
    return page.querySelector(selector)?.textContent?.replace(/\s+/g, ' ').trim() ?? '';
  }

  beforeEach(async () => {
    api = new FakeCourtsApi();
    geo = new FakeGeolocator();
    await TestBed.configureTestingModule({
      imports: [BestCourts],
      providers: [
        { provide: CourtsApi, useValue: api },
        { provide: Geolocator, useValue: geo },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(BestCourts);
    page = fixture.nativeElement as HTMLElement;
    await render();
  });

  it('asks for the best courts near Clifton, NJ right now as soon as it opens', () => {
    expect(api.queries).toEqual([{ lat: CLIFTON_NJ.lat, lng: CLIFTON_NJ.lng }]);
  });

  it('shows a loading state until the API answers', async () => {
    expect(text('[data-test=status]')).toContain('Finding courts');

    api.responses.next([]);
    await render();

    expect(page.querySelector('[data-test=status]')).toBeNull();
  });

  it('lists the courts in the order the API ranked them, with busyness and confidence', async () => {
    api.responses.next([
      court({ rank: 1, name: 'Veterans Memorial Park', level: 'QUIET', busyness: 0.31, confidence: 0.9, distanceKm: 2.7 }),
      court({ rank: 2, courtId: 4, name: 'Foley Field', level: 'BUSY', busyness: 0.72, confidence: 0.55, distanceKm: 7.12 }),
    ]);
    await render();

    const items = Array.from(page.querySelectorAll('[data-test=court]'));
    expect(items.length).toBe(2);

    const first = items[0].textContent!.replace(/\s+/g, ' ');
    expect(first).toContain('1');
    expect(first).toContain('Veterans Memorial Park');
    expect(first).toContain('Quiet');
    expect(first).toContain('2.7 km');
    expect(first).toContain('High confidence');

    const second = items[1].textContent!.replace(/\s+/g, ' ');
    expect(second).toContain('Foley Field');
    expect(second).toContain('Busy');
    expect(second).toContain('7.1 km');
    expect(second).toContain('Medium confidence');
  });

  it('draws each busyness meter at the score as a percentage', async () => {
    api.responses.next([court({ busyness: 0.31 })]);
    await render();

    const meter = page.querySelector('[data-test=court] meter') as HTMLMeterElement;
    expect(meter.value).toBe(31);
    expect(meter.max).toBe(100);
  });

  it('says so when there are no courts in range', async () => {
    api.responses.next([]);
    await render();

    expect(text('[data-test=empty]')).toContain('No courts');
    expect(page.querySelectorAll('[data-test=court]').length).toBe(0);
  });

  it("shows the API's error message instead of a list when the request fails", async () => {
    api.responses.error(new Error("Can't reach the GoodSpot API. Is it running?"));
    await render();

    expect(text('[data-test=error]')).toContain("Can't reach the GoodSpot API");
    expect(page.querySelectorAll('[data-test=court]').length).toBe(0);
  });

  it('can search again after an error', async () => {
    api.responses.error(new Error('boom'));
    await render();

    api.responses = new Subject<BestCourt[]>();
    (page.querySelector('[data-test=search]') as HTMLButtonElement).click();
    api.responses.next([court({})]);
    await render();

    expect(page.querySelector('[data-test=error]')).toBeNull();
    expect(page.querySelectorAll('[data-test=court]').length).toBe(1);
  });

  it('sends the chosen time when the user picks one instead of now', async () => {
    const when = page.querySelector('[data-test=when]') as HTMLInputElement;
    when.value = '2026-12-14T18:00';
    when.dispatchEvent(new Event('input'));
    (page.querySelector('[data-test=search]') as HTMLButtonElement).click();
    await render();

    const last = api.queries[api.queries.length - 1];
    // A datetime-local value has no offset: it means 18:00 on the browser's
    // own clock, which is exactly how new Date() reads it.
    expect(last.at).toEqual(new Date('2026-12-14T18:00'));
  });

  it("searches from the device's location when asked", async () => {
    (page.querySelector('[data-test=locate]') as HTMLButtonElement).click();
    await render();

    const last = api.queries[api.queries.length - 1];
    expect(last.lat).toBe(40.9);
    expect(last.lng).toBe(-74.2);
  });

  it('keeps the current search and explains when location is unavailable', async () => {
    geo.next = throwError(() => new Error('Location permission was denied.'));
    const before = api.queries.length;

    (page.querySelector('[data-test=locate]') as HTMLButtonElement).click();
    await render();

    expect(api.queries.length).toBe(before);
    expect(text('[data-test=locate-error]')).toContain('Location permission was denied.');
  });

  it('does not search with coordinates outside the valid range', async () => {
    const lat = page.querySelector('[data-test=lat]') as HTMLInputElement;
    lat.value = '95';
    lat.dispatchEvent(new Event('input'));
    await render();
    const before = api.queries.length;

    (page.querySelector('[data-test=search]') as HTMLButtonElement).click();
    await render();

    expect(api.queries.length).toBe(before);
    expect((page.querySelector('[data-test=search]') as HTMLButtonElement).disabled).toBe(true);
  });

  it('refuses an invalid search even when the form is submitted without the button', async () => {
    // The disabled button is only the first guard; a submit event (Enter in
    // some browsers, a script) must not get past search() either.
    const lng = page.querySelector('[data-test=lng]') as HTMLInputElement;
    lng.value = '-200';
    lng.dispatchEvent(new Event('input'));
    await render();
    const before = api.queries.length;

    page.querySelector('form')!.dispatchEvent(new Event('submit'));
    await render();

    expect(api.queries.length).toBe(before);
  });
});
