import React from "react";
import { formatTime } from "../format/dates";
import { useTimeZone } from "../session/PlantSession";

/** "Atualizar" com a hora da última leitura ao lado, igual em toda tela que relê sozinha. */
export function RefreshButton({
  at,
  refresh,
  busy = false,
}: Readonly<{ at?: string | null; refresh: () => void; busy?: boolean }>) {
  const zone = useTimeZone();
  return (
    <span className="row">
      {at && <small>Atualizado às {formatTime(at, zone)}</small>}
      <button type="button" disabled={busy} onClick={refresh}>
        Atualizar
      </button>
    </span>
  );
}
