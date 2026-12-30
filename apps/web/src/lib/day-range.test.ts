import { expect, it } from "vitest";
import { dayRange, localDateTimeToISO } from "./datetime";

it("starts on the first valid instant even if midnight was skipped",()=>{
  expect(dayRange("2018-11-04","America/Sao_Paulo")).toEqual({from:"2018-11-04T03:00:00.000Z",to:"2018-11-05T02:00:00.000Z"});
  expect(()=>localDateTimeToISO("2018-11-04T00:00","America/Sao_Paulo")).toThrow();
});
it("includes the first repeated midnight",()=>{
  expect(dayRange("2020-11-01","America/Havana").from).toBe("2020-11-01T04:00:00.000Z");
});
