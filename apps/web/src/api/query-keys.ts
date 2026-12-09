export const queryKeys = {
  preferences: { all: (ownerId: string, sessionEpoch: number) => ["preferences", ownerId, sessionEpoch] as const },
  goals: { all: (ownerId: string, sessionEpoch: number) => ["goals", ownerId, sessionEpoch] as const },
  microtasks: { all: (ownerId: string, sessionEpoch: number) => ["microtasks", ownerId, sessionEpoch] as const },
  mood: {
    all: (ownerId: string, sessionEpoch: number) => ["mood", ownerId, sessionEpoch] as const,
    entries: (ownerId: string, sessionEpoch: number, filters: { from?: string; to?: string; limit?: number }) => ["mood", ownerId, sessionEpoch, "entries", filters] as const,
  },
  system: {
    health: ["system", "health"] as const,
  },
  auth: {
    me: ["auth", "me"] as const,
    sessions: (ownerId: string, epoch: number) => ["auth", "sessions", ownerId, epoch] as const,
  },
  energy: {
    todayRoot: ["energy", "today"] as const,
    today: (day: string) => ["energy", "today", day] as const,
    profile: ["energy", "profile"] as const,
  },
  schedule: {
    itemsRoot: ["schedule", "items"] as const,
    items: (from: string, to: string) => ["schedule", "items", from, to] as const,
    rescueHistory: ["schedule", "rescue", "history"] as const,
  },
  review: {
    all: ["review"] as const,
    summary: (from: string, to: string) => ["review", "summary", from, to] as const,
  },
  workspaces: {
    all: ["workspaces"] as const,
    members: (workspaceId: string) => ["workspace", workspaceId, "members"] as const,
    availabilityRoot: (workspaceId: string) => ["workspace", workspaceId, "availability"] as const,
    availability: (workspaceId: string, from: string, to: string) =>
      ["workspace", workspaceId, "availability", from, to] as const,
    meetings: (workspaceId: string) => ["workspace", workspaceId, "meetings"] as const,
  },
  retention: {
    policy: ["retention", "policy"] as const,
  },
} as const;
