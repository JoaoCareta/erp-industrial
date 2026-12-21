import React from "react";
import { trendText, type FortnightItem } from "../domain/fortnight";

/** O desenho das barras: 15 de 4 px com 2 px entre elas, de 1,5 px (dia sem saída) a 20 px (o maior dia). */
const BAR = { width: 4, step: 6, floor: 1.5, top: 2, height: 22, radius: 1 };
const VIEW_WIDTH = 88;
const TALLEST = BAR.height - BAR.top;

/** A cor de cada direção. */
const CLASSES = { up: "trend-up", down: "trend-down", steady: "trend-flat" };

/** As barras dos 15 dias, do mais antigo a hoje, e a seta com a palavra e a variação. */
export function TrendCell({ item }: Readonly<{ item: FortnightItem }>) {
  const values = item.daily.map(Number);
  const max = Math.max(...values);
  const { arrow, word, percent } = trendText(item.trend);
  return (
    <span className={"trend " + CLASSES[item.trend.direction]}>
      <svg viewBox={"0 0 " + VIEW_WIDTH + " " + BAR.height} aria-hidden="true">
        {values.map((value, day) => {
          const height = max > 0 && value > 0 ? Math.max(BAR.floor, (TALLEST * value) / max) : BAR.floor;
          return (
            <rect
              key={day}
              x={day * BAR.step}
              y={BAR.height - height}
              width={BAR.width}
              height={height}
              rx={BAR.radius}
            />
          );
        })}
      </svg>
      <span>
        {arrow} {word} <small>{percent}</small>
      </span>
    </span>
  );
}
