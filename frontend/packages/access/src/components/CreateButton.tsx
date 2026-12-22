import React from "react";
import { focusOnMount } from "@erp/shared/ui/forms";
import type { Screen } from "../domain/administration";
import type { Administration } from "./useAdministration";

/** Abre um cadastro novo; quem desiste dele volta com o foco neste botão. */
export function CreateButton({
  admin,
  screen,
  children,
}: Readonly<{ admin: Administration; screen: Screen; children: string }>) {
  return (
    <button
      className="ua-primary"
      ref={admin.arrival.id === "new" ? focusOnMount : undefined}
      onClick={() => admin.open(screen)}
    >
      {children}
    </button>
  );
}
