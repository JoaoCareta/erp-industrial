import React, { useEffect, useRef, useState } from "react";
import type { Route } from "@erp/shared/navigation/routes";
import type { Plant } from "@erp/shared/session/PlantSession";
import { menuGroups, type menu } from "./menu";

/**
 * O menu em três grupos. No celular ele fica recolhido num botão com o nome da tela aberta. O
 * Financeiro é outro sistema: abre em outra aba e não troca a tela daqui (ADR 0038).
 */
export function StationMenu({
  entries,
  page,
  label,
  financeUrl,
  open,
}: Readonly<{
  entries: typeof menu;
  page: Route["page"] | null;
  label?: string;
  financeUrl: Plant["financeUrl"];
  open: (page: Route["page"]) => void;
}>) {
  const [expanded, setExpanded] = useState(false);
  const toggle = useRef<HTMLButtonElement>(null);
  // Esc recolhe o menu aberto no celular e devolve o foco ao botão que o abriu.
  useEffect(() => {
    if (!expanded) return;
    const close = (e: KeyboardEvent) => {
      if (e.key !== "Escape") return;
      setExpanded(false);
      toggle.current?.focus();
    };
    document.addEventListener("keydown", close);
    return () => document.removeEventListener("keydown", close);
  }, [expanded]);
  const groups = menuGroups.filter(
    (group) => entries.some((entry) => entry.group === group) || (group === "Comercial" && financeUrl),
  );
  return (
    <>
      <button
        ref={toggle}
        type="button"
        className="station-menu"
        aria-expanded={expanded}
        aria-controls="station-nav"
        onClick={() => setExpanded(!expanded)}
      >
        Menu{label && " · " + label}
      </button>
      <nav id="station-nav" className="station-nav" aria-label="Menu principal">
        {groups.map((group) => (
          <fieldset key={group} aria-label={group} className="station-group">
            <span aria-hidden="true">{group}</span>
            {entries
              .filter((entry) => entry.group === group)
              .map((entry) => (
                <button
                  key={entry.page}
                  type="button"
                  aria-current={entry.page === page ? "page" : undefined}
                  onClick={() => {
                    setExpanded(false);
                    open(entry.page);
                  }}
                >
                  {entry.label}
                </button>
              ))}
            {group === "Comercial" && financeUrl && (
              <a href={financeUrl} target="_blank" rel="noopener">
                Financeiro <span aria-hidden="true">↗</span>
                <span className="sr-only"> (abre em nova aba)</span>
              </a>
            )}
          </fieldset>
        ))}
      </nav>
    </>
  );
}
