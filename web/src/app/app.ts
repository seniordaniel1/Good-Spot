import { Component } from '@angular/core';
import { BestCourts } from './best-courts/best-courts';

/** Root component. v1 has one page, so no router yet. */
@Component({
  selector: 'app-root',
  imports: [BestCourts],
  template: '<app-best-courts />',
})
export class App {}
