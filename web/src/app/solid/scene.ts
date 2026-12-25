import { Component, ElementRef, effect, input, signal, viewChild } from '@angular/core';
import type { Pictures } from './pictures';

/**
 * A 3D picture beside the words of a page. It never says anything that the page does not also say in words, so screen
 * readers skip it, and without WebGL there is simply no picture.
 */
@Component({
  selector: 'atlas-scene',
  template: `<canvas #canvas [hidden]="flat()"></canvas>`,
  host: { 'aria-hidden': 'true' },
  styles: `
    :host {
      display: block;
      min-width: 0;
    }
    canvas {
      display: block;
      width: 100%;
      height: 100%;
      touch-action: pan-y;
    }
    canvas[hidden] {
      display: none;
    }
  `,
})
export class SceneView<K extends keyof Pictures> {
  readonly kind = input.required<K>();
  readonly data = input.required<Pictures[K]>();
  protected readonly flat = signal(false);
  private readonly canvas = viewChild.required<ElementRef<HTMLCanvasElement>>('canvas');
  private readonly show = signal<{ show(data: Pictures[K]): void } | null>(null);

  constructor() {
    effect((onCleanup) => {
      const canvas = this.canvas().nativeElement;
      const kind = this.kind();
      const calm = matchMedia('(prefers-reduced-motion: reduce)');
      const dark = matchMedia('(prefers-color-scheme: dark)');
      const undo: (() => void)[] = [];
      let left = false;
      import('./pictures')
        .then((m) => {
          if (left) {
            return;
          }
          const show = m.open(kind, canvas);
          const still = () => show.still(calm.matches);
          const paint = () => show.repaint();
          calm.addEventListener('change', still);
          dark.addEventListener('change', paint);
          undo.push(() => calm.removeEventListener('change', still), () => dark.removeEventListener('change', paint), () => show.dispose());
          still();
          paint();
          this.show.set(show);
        })
        .catch(() => this.flat.set(true));
      onCleanup(() => {
        left = true;
        undo.forEach((u) => u());
        this.show.set(null);
      });
    });
    effect(() => this.show()?.show(this.data()));
  }
}
