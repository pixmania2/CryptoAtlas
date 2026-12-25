import { Component, ViewEncapsulation, input } from '@angular/core';

/**
 * The coloured area at the top of a page: its heading, its one most important statement in large type, and a picture
 * beside them. The styles reach what a page puts inside, so that every page looks the same.
 */
@Component({
  selector: 'atlas-hero',
  template: `<ng-content />`,
  encapsulation: ViewEncapsulation.None,
  host: { '[style.background]': "'var(--field-' + field() + ')'" },
  styles: `
    atlas-hero {
      position: relative;
      display: grid;
      align-content: start;
      gap: 14px;
      min-height: 372px;
      padding: 28px 32px 30px;
      overflow: hidden;
    }
    atlas-hero > * {
      position: relative;
      z-index: 1;
      max-width: min(560px, 52%);
    }
    atlas-hero > .wide {
      max-width: none;
    }
    atlas-hero .big {
      margin-top: 10px;
      font: 800 clamp(38px, 4.3vw, 62px) / 0.98 var(--display);
      letter-spacing: -0.035em;
      text-wrap: balance;
      animation: hero-up 0.55s cubic-bezier(0.2, 0.9, 0.3, 1.15) backwards;
    }
    atlas-hero .lead {
      font-size: 16px;
      text-wrap: pretty;
      animation: hero-up 0.55s 0.07s cubic-bezier(0.2, 0.9, 0.3, 1.15) backwards;
    }
    @keyframes hero-up {
      from {
        translate: 0 26px;
      }
    }
    atlas-hero > atlas-scene {
      position: absolute;
      z-index: 0;
      inset: 0 0 0 auto;
      width: 50%;
      max-width: none;
    }
    @media (max-width: 760px) {
      atlas-hero {
        min-height: 0;
        padding: 20px 16px 0;
      }
      atlas-hero > * {
        max-width: none;
      }
      atlas-hero > atlas-scene {
        position: relative;
        order: 1;
        width: auto;
        height: 230px;
        margin: 0 -16px;
      }
    }
  `,
})
export class Hero {
  /** Which of the five field colours it has. */
  readonly field = input.required<1 | 2 | 3 | 4 | 5>();
}
