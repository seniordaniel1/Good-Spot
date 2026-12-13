import { ApplicationConfig, provideBrowserGlobalErrorListeners } from '@angular/core';
import { provideHttpClient, withFetch } from '@angular/common/http';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    // withFetch: HttpClient uses the browser's fetch() instead of XMLHttpRequest.
    provideHttpClient(withFetch()),
  ],
};
