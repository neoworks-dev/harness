# kotlinx.serialization keeps what it needs through its own consumer rules.

# TaggedSerializer writes a variant back by its class's name, which must stay its serial name.
-keepnames class dev.neoworks.neo.protocol.** { *; }
