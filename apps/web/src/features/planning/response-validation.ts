import type { components } from "@/api/schema";
import { isValidDay } from "@/lib/datetime";

type Schemas = components["schemas"];
type Goal = Schemas["GoalDTO"];
type Microtask = Schemas["MicrotaskDTO"];
type Validator = (value: unknown) => boolean;
type Shape<T> = { [K in keyof T]-?: Validator };

const isString = (value: unknown): value is string => typeof value === "string";
const isIdentifier = (value: unknown): value is string => isString(value) && value.trim().length > 0;
const isBoolean = (value: unknown): value is boolean => typeof value === "boolean";
const isDay = (value: unknown): value is string => isString(value) && isValidDay(value);
const isTimestamp = (value: unknown): value is string => isString(value) && isValidDay(value.slice(0, 10)) && /^\d{4}-\d{2}-\d{2}T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.\d+)?(?:Z|[+-](?:[01]\d|2[0-3]):[0-5]\d)$/.test(value) && Number.isFinite(Date.parse(value));
const nullable = (check: Validator): Validator => value => value === null || check(value);
const arrayOf = (check: Validator): Validator => value => Array.isArray(value) && value.every(check);
const priorities: readonly Schemas["Priority"][] = ["P0", "P1", "P2", "P3"];
const loads: readonly Schemas["CognitiveLoad"][] = ["low", "medium", "high"];

function hasShape<T extends object>(value: unknown, shape: Shape<T>): value is T {
  if (!value || typeof value !== "object" || Array.isArray(value)) return false;
  const record = value as Record<string, unknown>;
  return (Object.keys(shape) as Array<keyof T>).every(key => shape[key](record[String(key)]));
}

const stepShape = { id: isIdentifier, title: isString, completed: isBoolean } satisfies Shape<Schemas["GoalStep"]>;
const goalShape = {
  id: isIdentifier, userId: isIdentifier, title: isString, description: isString,
  deadline: nullable(isDay), priority: value => priorities.includes(value as Schemas["Priority"]),
  steps: arrayOf(value => hasShape(value, stepShape)), createdAt: isTimestamp, updatedAt: isTimestamp,
} satisfies Shape<Goal>;
const taskShape = {
  id: isIdentifier, userId: isIdentifier, goalId: nullable(isIdentifier), title: isString, description: isString,
  durationMinutes: value => typeof value === "number" && Number.isFinite(value) && Number.isInteger(value),
  priority: value => priorities.includes(value as Schemas["Priority"]), cognitiveLoad: value => loads.includes(value as Schemas["CognitiveLoad"]),
  tags: arrayOf(isString), completed: isBoolean, completedAt: nullable(isTimestamp), archived: isBoolean,
  createdAt: isTimestamp, updatedAt: isTimestamp,
} satisfies Shape<Microtask>;

export function isGoalDTO(value: unknown): value is Goal { return hasShape(value, goalShape); }
export function isMicrotaskDTO(value: unknown): value is Microtask { return hasShape(value, taskShape); }

function invalidResponse(context: string): Error { return new Error(`${context}无法确认，原始输入与旧记录已保留；请先核对云端记录再继续。`); }
export function assertGoalResponse(value: unknown, ownerId: string, context = "云端响应", expectedId?: string): asserts value is Goal {
  if (!isGoalDTO(value) || value.userId !== ownerId || (expectedId !== undefined && value.id !== expectedId)) throw invalidResponse(context);
}
export function assertMicrotaskResponse(value: unknown, ownerId: string, context = "云端响应", expectedId?: string): asserts value is Microtask {
  if (!isMicrotaskDTO(value) || value.userId !== ownerId || (expectedId !== undefined && value.id !== expectedId)) throw invalidResponse(context);
}

function validItems<T extends { id: string; userId: string }>(value: unknown, ownerId: string, check: (item: unknown) => item is T, count?: number): boolean {
  return Array.isArray(value) && (count === undefined || value.length === count) && value.every(item => check(item) && item.userId === ownerId) && new Set(value.map(item => item.id)).size === value.length;
}
export function assertGoalListResponse(value: unknown, ownerId: string, context = "云端响应"): asserts value is Schemas["GoalListResponse"] {
  if (!hasShape(value, { items: items => validItems(items, ownerId, isGoalDTO) } satisfies Shape<Schemas["GoalListResponse"]>)) throw invalidResponse(context);
}
export function assertMicrotaskListResponse(value: unknown, ownerId: string, context = "云端响应", count?: number): asserts value is Schemas["MicrotaskListResponse"] {
  if (!hasShape(value, { items: items => validItems(items, ownerId, isMicrotaskDTO, count) } satisfies Shape<Schemas["MicrotaskListResponse"]>)) throw invalidResponse(context);
}
