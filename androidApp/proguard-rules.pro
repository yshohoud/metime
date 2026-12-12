# MeTime release rules. Keep this list short and justified.

# The media session hears the player through a proxy of Player.Listener (player/SessionListener.kt):
# keep the interface whole so a release build can't prune or reshape the events it passes on.
-keep interface androidx.media3.common.Player$Listener { *; }
