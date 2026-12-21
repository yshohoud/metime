@testable import MeTime
import Testing

@MainActor
struct SplashHoldTests {
    @Test
    func staysOneSecondThenEnds() async {
        #expect(SplashHold.seconds == 1)
        let hold = SplashHold(seconds: 0.05)
        #expect(hold.isHolding)
        await hold.wait()
        #expect(!hold.isHolding)
    }

    @Test
    func aClosedWindowDoesNotEndIt() async {
        let hold = SplashHold(seconds: 60)
        let window = Task { await hold.wait() }
        window.cancel()
        await window.value
        #expect(hold.isHolding)
    }

    @Test
    func aMessageEndsItAtOnce() {
        let hold = SplashHold(seconds: 60)
        hold.end()
        #expect(!hold.isHolding)
    }
}
