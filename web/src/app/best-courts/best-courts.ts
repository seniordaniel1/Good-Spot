import { Component, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { Observable, Subject, catchError, map, of, startWith, switchMap } from 'rxjs';
import { BestCourt, BestCourtsQuery } from '../courts/best-court';
import { CourtsApi } from '../courts/courts-api';
import { confidenceLabel, formatDistance, levelLabel, toPercent } from '../courts/format';
import { Geolocator } from '../courts/geolocator';

/** Where the search starts: the centre of Clifton, NJ, where the seed courts are. */
export const CLIFTON_NJ = { lat: 40.8584, lng: -74.1638 } as const;

/** Everything the results area can show. One value at a time, never a mix. */
type Results =
  | { kind: 'loading' }
  | { kind: 'loaded'; courts: BestCourt[] }
  | { kind: 'failed'; message: string };

/**
 * The whole v1 web app: "where should I go at time T?" as a ranked list.
 *
 * Ranking is entirely the API's job (GET /courts/best). This page only asks
 * and displays, so there is exactly one implementation of the ranking.
 */
@Component({
  selector: 'app-best-courts',
  imports: [ReactiveFormsModule],
  templateUrl: './best-courts.html',
  styleUrl: './best-courts.css',
})
export class BestCourts {
  private readonly api = inject(CourtsApi);
  private readonly geolocator = inject(Geolocator);

  protected readonly form = new FormGroup({
    lat: new FormControl<number>(CLIFTON_NJ.lat, {
      nonNullable: true,
      validators: [Validators.required, Validators.min(-90), Validators.max(90)],
    }),
    lng: new FormControl<number>(CLIFTON_NJ.lng, {
      nonNullable: true,
      validators: [Validators.required, Validators.min(-180), Validators.max(180)],
    }),
    // '' = now. Otherwise a datetime-local value like "2026-12-14T18:00".
    when: new FormControl<string>('', { nonNullable: true }),
  });

  /** Every search the user asks for, in order. */
  private readonly searches = new Subject<BestCourtsQuery>();

  /**
   * switchMap: a new search cancels the request still in flight for the old
   * one, so a slow answer to an old question can never overwrite the answer
   * to the new one. catchError sits INSIDE the switchMap so one failed
   * request ends only that request, not the whole stream of searches.
   */
  protected readonly results = toSignal(
    this.searches.pipe(
      startWith(this.query()),
      switchMap((q) => this.load(q)),
    ),
    { initialValue: { kind: 'loading' } as Results },
  );

  protected readonly locateError = signal<string | null>(null);

  // Formatting helpers, exposed to the template.
  protected readonly levelLabel = levelLabel;
  protected readonly confidenceLabel = confidenceLabel;
  protected readonly toPercent = toPercent;
  protected readonly formatDistance = formatDistance;

  search(): void {
    if (this.form.invalid) {
      return;
    }
    this.searches.next(this.query());
  }

  useMyLocation(): void {
    this.locateError.set(null);
    this.geolocator.current().subscribe({
      next: ({ lat, lng }) => {
        this.form.patchValue({ lat: round(lat), lng: round(lng) });
        this.search();
      },
      error: (e: Error) => this.locateError.set(e.message),
    });
  }

  private query(): BestCourtsQuery {
    const { lat, lng, when } = this.form.getRawValue();
    return when ? { lat, lng, at: new Date(when) } : { lat, lng };
  }

  private load(q: BestCourtsQuery): Observable<Results> {
    return this.api.best(q).pipe(
      map((courts): Results => ({ kind: 'loaded', courts })),
      catchError((e: Error) => of<Results>({ kind: 'failed', message: e.message })),
      startWith<Results>({ kind: 'loading' }),
    );
  }
}

/** Four decimals is about 11 m: plenty for ranking, and readable in the form. */
function round(degrees: number): number {
  return Math.round(degrees * 10_000) / 10_000;
}
