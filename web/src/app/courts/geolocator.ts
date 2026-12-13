import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';

export interface LatLng {
  lat: number;
  lng: number;
}

/**
 * The browser's Geolocation API as an Observable, behind a class so tests can
 * swap in a fake (jsdom has no geolocation).
 *
 * The position is only used as the search point for one request. It is never
 * sent anywhere else or stored, which keeps v1 inside its no-user-data rule.
 * Browsers only allow geolocation on https:// or localhost.
 */
@Injectable({ providedIn: 'root' })
export class Geolocator {
  current(): Observable<LatLng> {
    return new Observable<LatLng>((subscriber) => {
      if (!('geolocation' in navigator)) {
        subscriber.error(new Error('This browser does not share its location.'));
        return;
      }
      navigator.geolocation.getCurrentPosition(
        (pos) => {
          subscriber.next({ lat: pos.coords.latitude, lng: pos.coords.longitude });
          subscriber.complete();
        },
        (err) => subscriber.error(new Error(reason(err))),
        // Coarse is plenty to rank courts several km apart, and faster.
        { enableHighAccuracy: false, timeout: 10_000, maximumAge: 300_000 },
      );
    });
  }
}

function reason(err: GeolocationPositionError): string {
  switch (err.code) {
    case err.PERMISSION_DENIED:
      return 'Location permission was denied.';
    case err.TIMEOUT:
      return 'Finding your location took too long.';
    default:
      return 'Your location is unavailable right now.';
  }
}
