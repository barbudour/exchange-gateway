import { beforeAll, describe, expect, it } from "vitest";

let istina: typeof import("../../api/client");
beforeAll(async () => {
  istina = await import("../../api/client");
});
import { ApiFailure } from "../../api/types";

describe("describeFailure", () => {
  it("объясняет отсутствие пользователя", () => {
    expect(istina.describeFailure(new ApiFailure(401, null, "x"))).toContain(
      "выберите демо-пользователя",
    );
  });

  it("берёт текст ошибки роли из ответа", () => {
    expect(istina.describeFailure(new ApiFailure(403, { error: "нет доступа" }, "x"))).toBe(
      "нет доступа",
    );
  });

  it("по умолчанию пишет «нет прав», если тело пустое", () => {
    expect(istina.describeFailure(new ApiFailure(403, null, "x"))).toBe("нет прав для этой роли");
  });

  it("сообщает про ненайденное задание", () => {
    expect(istina.describeFailure(new ApiFailure(404, null, "x"))).toBe("задание не найдено");
  });

  it("добавляет код к прочим ошибкам", () => {
    expect(istina.describeFailure(new ApiFailure(500, { error: "сбой" }, "x"))).toBe(
      "сбой (HTTP 500)",
    );
  });

  it("возвращает сообщение обычной ошибки", () => {
    expect(istina.describeFailure(new Error("boom"))).toBe("boom");
  });

  it("строки приводит к тексту", () => {
    expect(istina.describeFailure("что-то")).toBe("что-то");
  });
});

describe("duplicateSource", () => {
  it("достаёт id похожего задания из 409", () => {
    const e = new ApiFailure(409, { error: "дубль", similarJobId: "job-7" }, "x");
    expect(istina.duplicateSource(e)).toBe("job-7");
  });

  it("возвращает null, если id нет", () => {
    expect(istina.duplicateSource(new ApiFailure(409, { error: "дубль" }, "x"))).toBeNull();
  });

  it("возвращает null для другого статуса", () => {
    expect(
      istina.duplicateSource(new ApiFailure(400, { error: "e", similarJobId: "a" }, "x")),
    ).toBeNull();
  });

  it("возвращает null для постороннего значения", () => {
    expect(istina.duplicateSource({ similarJobId: "a" })).toBeNull();
  });
});
