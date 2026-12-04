import React, { useRef } from "react";
import { categoryLabels, nextCategory, stockCategories } from "../domain/categories";
import type { StockCategory } from "../domain/movements";

/** Abas de categoria com navegação por setas, Home e End (padrão ARIA de abas). */
export function StockTabs({ tab, choose }: Readonly<{ tab: StockCategory; choose: (next: StockCategory) => void }>) {
  const buttons = useRef(new Map<StockCategory, HTMLButtonElement>());
  function navigate(event: React.KeyboardEvent<HTMLButtonElement>) {
    const next = nextCategory(tab, event.key);
    if (next === undefined) return;
    event.preventDefault();
    choose(next);
    buttons.current.get(next)?.focus();
  }
  return (
    <div className="stock-tabs" role="tablist" aria-label="Categoria de estoque">
      {stockCategories.map((category) => (
        <button
          type="button"
          role="tab"
          id={"stock-tab-" + category}
          key={category}
          ref={(button) => {
            if (button) buttons.current.set(category, button);
          }}
          aria-selected={category === tab}
          aria-controls="stock-category-panel"
          tabIndex={category === tab ? 0 : -1}
          onClick={() => choose(category)}
          onKeyDown={navigate}
        >
          {categoryLabels[category]}
        </button>
      ))}
    </div>
  );
}
