<script lang="ts">
  // The tab the agent drives, small, at the chat's top right while it is live (`shell.card`).
  // Pressing it opens it large.
  import { Image, Text, View } from "@neoworks/svelte-gpui/ui";
  import { useCtx } from "../../kernel/slots/context.ts";
  import { live } from "./state.svelte.ts";

  const WIDTH = 240;

  const { daemon } = useCtx();
  const p = $derived(daemon.palette);
  const frame = $derived(live.frame);
</script>

{#if frame && !live.open}
  <View
    onpress={() => (live.open = true)}
    style={{
      width: WIDTH,
      radius: 10,
      overflow: "hidden",
      background: p.bg,
      borderWidth: frame.controlled ? 2 : 1,
      borderColor: frame.controlled ? p.accent : p.border,
      shadow: { y: 4, blur: 16, color: "rgba(0, 0, 0, 0.35)" },
    }}
    hover={{ borderColor: p.accent }}
  >
    <Image
      src={`data:image/jpeg;base64,${frame.data}`}
      fit="cover"
      style={{ width: WIDTH, height: Math.round((WIDTH * frame.height) / frame.width) }}
    />
    <View style={{ direction: "row", align: "center", gap: 6, paddingX: 8, paddingY: 5 }}>
      <View style={{ width: 6, height: 6, radius: 3, background: frame.controlled ? p.accent : p.danger }} />
      <Text style={{ flex: 1, minWidth: 0, truncate: true, fontSize: p.text.body - 1 }}>
        {frame.controlled ? "You have the browser" : frame.title || "Browser"}
      </Text>
    </View>
  </View>
{/if}
