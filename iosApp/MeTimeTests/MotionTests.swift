import Testing
@testable import MeTime

/// T058: decorative entrance motion is off under Reduce Motion (FR-015c).
struct MotionTests {
    @Test func reduceMotionStopsEntranceMotion() {
        #expect(Entrance.isStill(reduceMotion: true, enabled: true))
        #expect(Entrance.isStill(reduceMotion: false, enabled: false))
        #expect(!Entrance.isStill(reduceMotion: false, enabled: true))
    }
}
