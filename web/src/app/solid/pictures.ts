import { Futures } from './futures';
import { Gates, GatesData } from './gates';
import { Pit, PitData } from './pit';
import { Podium, PodiumData } from './podium';
import type { Show } from './show';
import { Stairs, StairsData } from './stairs';

/** What each picture shows. */
export interface Pictures {
  pit: PitData;
  podium: PodiumData;
  /** The chance, from 0 to 1. */
  futures: number;
  stairs: StairsData;
  gates: GatesData;
}

const ALL: { [K in keyof Pictures]: new (canvas: HTMLCanvasElement) => Show<Pictures[K]> } = { pit: Pit, podium: Podium, futures: Futures, stairs: Stairs, gates: Gates };

export function open<K extends keyof Pictures>(kind: K, canvas: HTMLCanvasElement): Show<Pictures[K]> {
  return new ALL[kind](canvas);
}
