/**
 * One entry of GET /courts/best, field for field as the API's
 * BestCourtResponse record serialises it. Kept by hand, not generated: the
 * OpenAPI spec arrives in session 17, and generating client types from it is
 * the natural next step then.
 */
export interface BestCourt {
  /** 1 = best. */
  rank: number;
  courtId: number;
  name: string;
  lat: number;
  lng: number;
  /** Courts mapped at the site in OpenStreetMap; not authoritative. */
  courtCount: number;
  distanceKm: number;
  /** 0 (empty) to 1 (packed). A relative forecast, not a head count. */
  busyness: number;
  level: BusynessLevel;
  /** 0 to 1: how much of the expected evidence the score had. */
  confidence: number;
  /** 0 to 1, higher is better: the number the API sorted on. */
  rankScore: number;
}

export type BusynessLevel = 'QUIET' | 'MODERATE' | 'BUSY';

/** What the page asks the API. No `at` means "now", on the server's clock. */
export interface BestCourtsQuery {
  lat: number;
  lng: number;
  at?: Date;
}
