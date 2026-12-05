import { describe, expect, it } from "vitest";
import { parseWsEvent } from "./ws";

describe("planning.updated parsing", () => {
  it.each(["goals", "microtasks", "mood"])("accepts the %s scope", scope => {
    const event = {
      version: 1,
      eventId: "11111111-1111-4111-8111-111111111111",
      occurredAt: "2026-12-05T00:00:00Z",
      type: "planning.updated",
      payload: {
        userId: "22222222-2222-4222-8222-222222222222",
        scope,
        action: "created",
        itemIds: ["33333333-3333-4333-8333-333333333333"],
      },
    };
    expect(parseWsEvent(JSON.stringify(event))).toEqual(event);
  });
});
