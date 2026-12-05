import { act, create } from "react-test-renderer";
import { describe, expect, it } from "vitest";
import { useAsync } from "../useAsync";

type State = ReturnType<typeof useAsync<unknown>>;

function mount(fn: () => Promise<unknown>) {
  let latest: State | null = null;
  function Probe() {
    latest = useAsync(fn, []);
    return null;
  }
  let root: ReturnType<typeof create> | null = null;
  act(() => {
    root = create(<Probe />);
  });
  return {
    get state(): State {
      if (!latest) throw new Error("хук не смонтирован");
      return latest;
    },
    reload: () => act(() => latest?.reload()),
    unmount: () => act(() => root?.unmount()),
  };
}

describe("useAsync", () => {
  it("стартует в загрузке без данных", async () => {
    const h = mount(() => Promise.resolve({ ok: true }));
    expect(h.state.loading).toBe(true);
    expect(h.state.data).toBeNull();
    expect(h.state.error).toBeNull();
    await act(async () => {});
    expect(h.state.loading).toBe(false);
    expect(h.state.data).toEqual({ ok: true });
    h.unmount();
  });

  it("складывает текст ошибки и обнуляет данные", async () => {
    const h = mount(() => Promise.reject(new Error("сеть легла")));
    await act(async () => {});
    expect(h.state.loading).toBe(false);
    expect(h.state.error).toBe("сеть легла");
    expect(h.state.data).toBeNull();
    h.unmount();
  });

  it("повторяет запрос по reload", async () => {
    let calls = 0;
    const h = mount(() => {
      calls += 1;
      return Promise.resolve(calls);
    });
    await act(async () => {});
    expect(calls).toBe(1);
    h.reload();
    await act(async () => {});
    expect(calls).toBe(2);
    expect(h.state.data).toBe(2);
    h.unmount();
  });

  it("не трогает состояние после размонтирования", async () => {
    let resolveFn: ((v: string) => void) | null = null;
    const h = mount(
      () =>
        new Promise<string>((res) => {
          resolveFn = res;
        }),
    );
    h.unmount();
    await act(async () => {
      resolveFn?.("поздно");
    });
    expect(h.state.data).toBeNull();
  });
});
