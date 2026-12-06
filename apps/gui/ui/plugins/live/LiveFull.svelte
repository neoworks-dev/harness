<script lang="ts">
  // The tab the agent drives, large over the window (`shell.overlay`). Take over hands the user the
  // tab: the pointer and the wheel act in the page where they are, and the field under it types
  // into the page; the agent's commands wait until Hand back or closing.
  import { Button, Icon, Image, Input, Text, View } from "@neoworks/svelte-gpui/ui";
  import type { KeyEvent, PointerEvent, WheelEvent } from "@neoworks/svelte-gpui/ui";
  import xIcon from "@phosphor-icons/core/regular/x.svg";
  import { useCtx } from "../../kernel/slots/context.ts";
  import { fitOf, KEYS, press, toPage, typed } from "./live.ts";
  import { live } from "./state.svelte.ts";

  const { daemon } = useCtx();
  const p = $derived(daemon.palette);
  const frame = $derived(live.frame);
  const held = $derived(frame?.controlled === true);

  let box = $state({ width: 1, height: 1 });
  const fit = $derived(frame ? fitOf(box.width, box.height, frame.width, frame.height) : undefined);
  let text = $state("");
  let pressed = false;

  function at(e: PointerEvent): { x: number; y: number } | undefined {
    if (!frame || !fit) return undefined;
    return toPage(fit, e.x, e.y, frame.width, frame.height);
  }

  function down(e: PointerEvent): void {
    const point = at(e);
    if (!held || !point) return;
    pressed = true;
    live.input([{ type: "pointer", action: "down", ...point, button: e.button < 0 ? 0 : e.button }]);
  }

  function move(e: PointerEvent): void {
    const point = at(e);
    if (!held || !pressed || !point) return;
    live.input([{ type: "pointer", action: "move", ...point }]);
  }

  function up(e: PointerEvent): void {
    if (!pressed) return;
    pressed = false;
    const point = at(e);
    if (point) live.input([{ type: "pointer", action: "up", ...point, button: e.button < 0 ? 0 : e.button }]);
  }

  let pointer = { x: 0, y: 0 };
  function hover(e: PointerEvent): void {
    pointer = at(e) ?? pointer;
    move(e);
  }

  function wheel(e: WheelEvent): void {
    if (!held || !fit) return;
    live.input([{ type: "wheel", ...pointer, dx: e.dx / fit.scale, dy: e.dy / fit.scale }]);
  }

  function changed(next: string): void {
    live.input(typed(text, next));
    text = next;
  }

  function key(e: KeyEvent): void {
    const name = KEYS[e.key];
    if (name === undefined || e.ctrl || e.alt || e.meta) return;
    // Backspace and Delete edit the field while it has text; on an empty field they reach the page.
    if ((e.key === "Backspace" || e.key === "Delete") && text !== "") return;
    live.input(press(name));
    if (e.key === "Enter") text = "";
    e.preventDefault();
    e.stopPropagation();
  }

  const bar = { size: 32, radius: 8, align: "center", justify: "center" } as const;
</script>

{#if frame && live.open}
  <View style={{ position: "absolute", inset: 0, background: p.bg, padding: p.space.l, gap: p.space.m }}>
    <View style={{ direction: "row", align: "center", gap: p.space.m }}>
      <View style={{ flex: 1, minWidth: 0 }}>
        <Text style={{ fontWeight: 600, truncate: true }}>{frame.title || "Browser"}</Text>
        {#if frame.url}<Text style={{ color: p.muted, truncate: true, fontSize: p.text.body - 1 }}>{frame.url}</Text>{/if}
      </View>
      <Button
        onpress={() => live.control(!held)}
        style={{ paddingX: 14, height: 32, radius: 8, background: held ? p.band : p.accent, color: held ? p.fg : "#ffffff" }}
      >
        <Text style={{ fontWeight: 600 }}>{held ? "Hand back" : "Take over"}</Text>
      </Button>
      <Button onpress={() => live.close()} style={bar} hover={{ background: p.band }}>
        <Icon svg={xIcon} size={18} />
      </Button>
    </View>

    <View
      style={{ flex: 1, minHeight: 0, radius: 8, overflow: "hidden", background: "#000000", borderWidth: held ? 2 : 0, borderColor: p.accent }}
      onresize={(r) => (box = { width: r.width, height: r.height })}
      ondown={down}
      onmove={hover}
      onup={up}
      onwheel={wheel}
    >
      <Image src={`data:image/jpeg;base64,${frame.data}`} fit="contain" style={{ width: "full", height: "full" }} />
    </View>

    {#if held}
      <View style={{ direction: "row", align: "center", gap: p.space.m }}>
        <Input
          value={text}
          oninput={changed}
          placeholder="Type into the page"
          style={{ flex: 1, minWidth: 0, color: p.fg }}
          onkey={key}
        />
        <Text style={{ color: p.muted, fontSize: p.text.body - 1 }}>The agent waits while you have it</Text>
      </View>
    {/if}
  </View>
{/if}
