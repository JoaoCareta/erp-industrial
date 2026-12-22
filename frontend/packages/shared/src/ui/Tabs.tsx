import React, { useRef } from "react";

export type Tab<T extends string> = { id: T; label: string };

/** Avança com as setas e dá a volta; Home e End vão às pontas. Outra tecla não troca de aba. */
function moved(count: number, at: number, key: string): number | undefined {
  const target = { ArrowRight: at + 1, ArrowLeft: at - 1 + count, Home: 0, End: count - 1 }[key];
  return target === undefined ? undefined : target % count;
}

/**
 * Abas com navegação por setas, Home e End (padrão ARIA). [panel]: o id do painel que as abas trocam; o painel se nomeia
 * com `aria-labelledby={panel + "-tab-" + current}`.
 */
export function Tabs<T extends string>({
  label,
  tabs,
  current,
  choose,
  panel,
}: Readonly<{ label: string; tabs: readonly Tab<T>[]; current: T; choose: (id: T) => void; panel: string }>) {
  const buttons = useRef(new Map<T, HTMLButtonElement>());
  function navigate(event: React.KeyboardEvent) {
    const at = tabs.findIndex((tab) => tab.id === current);
    const next = moved(tabs.length, at, event.key);
    if (next === undefined) return;
    event.preventDefault();
    choose(tabs[next].id);
    buttons.current.get(tabs[next].id)?.focus();
  }
  return (
    <div className="tabs" role="tablist" aria-label={label}>
      {tabs.map((tab) => (
        <button
          type="button"
          role="tab"
          id={panel + "-tab-" + tab.id}
          key={tab.id}
          ref={(button) => {
            if (button) buttons.current.set(tab.id, button);
          }}
          aria-selected={tab.id === current}
          aria-controls={panel}
          tabIndex={tab.id === current ? 0 : -1}
          onClick={() => choose(tab.id)}
          onKeyDown={navigate}
        >
          {tab.label}
        </button>
      ))}
    </div>
  );
}
