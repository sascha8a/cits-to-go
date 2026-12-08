package org.opentrafficmap.citstogo.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentrafficmap.citstogo.data.LinkState
import org.opentrafficmap.citstogo.transport.ConnectionMode
import org.opentrafficmap.citstogo.transport.LinkFailure
import org.opentrafficmap.citstogo.transport.UsbCandidate

class LinkSupervisorTest {
    private var now = 0L

    private fun receiver(name: String = "esp", permitted: Boolean = true) =
        LinkCandidate(UsbCandidate(name, 0x303a, 0x1001), permitted)
    private fun stick(name: String = "stick", permitted: Boolean = true) =
        LinkCandidate(UsbCandidate(name, 0x0781, 0x5567), permitted)
    private fun attached(vararg devices: LinkCandidate, promptFree: Boolean = true) =
        LinkEnvironment(devices.toList(), permissionPromptFree = promptFree)

    private fun supervisor(requested: String? = null, mode: ConnectionMode = ConnectionMode.USB) =
        LinkSupervisor(mode, requested) { now }

    /** A plug-in followed by the boot pause; returns the step that acts on the device. */
    private fun LinkSupervisor.plugIn(name: String, env: LinkEnvironment): LinkStep {
        val settling = on(LinkEvent.Attached(name), env)
        assertNull(settling.action)
        now += LinkSupervisor.SETTLE_MS
        return on(LinkEvent.Timer, env)
    }

    private fun LinkSupervisor.fail(env: LinkEnvironment, failure: LinkFailure = LinkFailure.IoError) =
        on(LinkEvent.Failed(failure, failure.name), env)

    /** Polls once a second until [until] or until the supervisor stops its timer; returns the last step. */
    private fun LinkSupervisor.pollUntil(until: Long, env: LinkEnvironment): LinkStep {
        var step: LinkStep
        do {
            now += 1_000
            step = on(LinkEvent.Timer, env)
        } while (now < until && step.timerMs != null)
        return step
    }

    private fun assertFailed(cause: LinkFailure, step: LinkStep) {
        assertEquals(cause, (step.link as LinkState.Failed).cause)
        assertNull(step.timerMs)
        assertNull(step.action)
    }

    @Test fun permittedReceiverIsOpenedAndVerificationStopsThePoll() {
        val link = supervisor()
        val env = attached(receiver())
        val start = link.on(LinkEvent.Start, env)
        assertEquals(LinkAction.Open("esp"), start.action)
        assertEquals(1_000L, start.timerMs)
        assertEquals(1_000L, link.on(LinkEvent.Opened, env).timerMs)
        assertNull(link.on(LinkEvent.Verified, env).timerMs)
        now += 3_600_000
        assertNull(link.on(LinkEvent.Timer, env).link)
    }

    @Test fun headUnitWithoutReceiverOpensNothingAndGivesUpAfterThirtySeconds() {
        val link = supervisor()
        val env = attached(stick("wifi"), stick("dab"))
        val start = link.on(LinkEvent.Start, env)
        assertEquals(LinkState.WaitingForDevice, start.link)
        assertNull(start.action)
        assertEquals(1_000L, link.pollUntil(29_000, env).timerMs)
        assertFailed(LinkFailure.NoDevice, link.pollUntil(30_000, env))
    }

    @Test fun lateReceiverIsOpenedOnAttach() {
        val link = supervisor()
        link.on(LinkEvent.Start, attached())
        assertEquals(LinkAction.Open("esp"), link.plugIn("esp", attached(receiver())).action)
    }

    @Test fun lateReceiverIsAlsoFoundByThePoll() {
        val link = supervisor()
        link.on(LinkEvent.Start, attached())
        now += 1_000
        assertNull(link.on(LinkEvent.Timer, attached(receiver())).action)
        now += 1_000
        assertEquals(LinkAction.Open("esp"), link.on(LinkEvent.Timer, attached(receiver())).action)
    }

    @Test fun failuresRetryEverySecondAndFailWithTheLastCause() {
        val link = supervisor()
        val env = attached(receiver())
        link.on(LinkEvent.Start, env)
        repeat(29) {
            val retry = link.fail(env, LinkFailure.OpenDenied)
            assertEquals(LinkState.Retry(LinkFailure.OpenDenied, "OpenDenied", 30_000), retry.link)
            assertEquals(1_000L, retry.timerMs)
            now += 1_000
            assertEquals(LinkAction.Open("esp"), link.on(LinkEvent.Timer, env).action)
        }
        now = 30_000
        assertFailed(LinkFailure.OpenDenied, link.fail(env, LinkFailure.OpenDenied))
        assertNull(link.on(LinkEvent.Timer, env).action)
    }

    @Test fun anOpenStillRunningAtTheDeadlineIsAbandoned() {
        val link = supervisor()
        val env = attached(receiver())
        link.on(LinkEvent.Start, env)
        val step = link.pollUntil(30_000, env)
        assertNotNull(step.close)
        assertFailed(LinkFailure.IoError, step)
    }

    @Test fun anOpenPortAtTheDeadlineIsLeftToVerify() {
        val link = supervisor()
        val env = attached(receiver())
        link.on(LinkEvent.Start, env)
        link.on(LinkEvent.Opened, env)
        now = 31_000
        assertNull(link.on(LinkEvent.Timer, env).close)
        assertFailed(LinkFailure.NoCtgData, link.fail(env, LinkFailure.NoCtgData))
    }

    @Test fun aLostReceiverGetsAFreshWindow() {
        val link = supervisor()
        val env = attached(receiver())
        link.on(LinkEvent.Start, env)
        link.on(LinkEvent.Opened, env)
        link.on(LinkEvent.Verified, env)
        now = 600_000
        assertEquals(LinkState.Retry(LinkFailure.Silent, "Silent", 630_000), link.fail(env, LinkFailure.Silent).link)
    }

    @Test fun reEnumerationUnderANewNameIsFollowed() {
        val link = supervisor(requested = "esp")
        link.on(LinkEvent.Start, attached(receiver()))
        link.on(LinkEvent.Verified, attached(receiver()))
        now = 100_000
        val detached = link.on(LinkEvent.Detached("esp"), attached(receiver()))
        assertEquals("device detached", detached.close)
        assertEquals(LinkState.WaitingForDevice, detached.link)
        assertNull(detached.action)
        assertEquals(1_000L, detached.timerMs)
        assertEquals(LinkAction.Open("esp2"), link.plugIn("esp2", attached(receiver("esp2"))).action)
    }

    @Test fun detachingAnotherDeviceChangesNothing() {
        val link = supervisor()
        link.on(LinkEvent.Start, attached(receiver(), stick()))
        val step = link.on(LinkEvent.Detached("stick"), attached(receiver()))
        assertNull(step.close)
        assertNull(step.link)
    }

    @Test fun aReceiverThatNeverSendsDataIsSkippedForTheOtherOne() {
        val link = supervisor()
        val env = attached(receiver("a"), receiver("b"))
        assertEquals(LinkAction.Open("a"), link.on(LinkEvent.Start, env).action)
        repeat(2) {
            link.fail(env, LinkFailure.NoCtgData)
            assertEquals(LinkAction.Open("a"), link.on(LinkEvent.Timer, env).action)
        }
        link.fail(env, LinkFailure.NoCtgData)
        assertEquals(LinkAction.Open("b"), link.on(LinkEvent.Timer, env).action)
    }

    @Test fun theOnlyReceiverIsNeverExcluded() {
        val link = supervisor()
        val env = attached(receiver())
        link.on(LinkEvent.Start, env)
        repeat(4) {
            link.fail(env, LinkFailure.NoCtgData)
            assertEquals(LinkAction.Open("esp"), link.on(LinkEvent.Timer, env).action)
        }
    }

    @Test fun missingPermissionPromptsOnce() {
        val link = supervisor()
        val env = attached(receiver(permitted = false))
        val start = link.on(LinkEvent.Start, env)
        assertEquals(LinkState.WaitingForPermission("esp"), start.link)
        assertEquals(LinkAction.RequestPermission("esp"), start.action)
        assertNull(link.on(LinkEvent.Timer, env).action)
        // The dialog closing resumes the Activity before an answer arrives.
        assertNull(link.on(LinkEvent.Resumed, env).action)
    }

    @Test fun anotherOpenPromptDelaysOurs() {
        val link = supervisor()
        assertNull(link.on(LinkEvent.Start, attached(receiver(permitted = false), promptFree = false)).action)
        assertEquals(
            LinkAction.RequestPermission("esp"),
            link.on(LinkEvent.Timer, attached(receiver(permitted = false))).action,
        )
    }

    @Test fun grantedPermissionOpensTheDevice() {
        val link = supervisor()
        link.on(LinkEvent.Start, attached(receiver(permitted = false)))
        val step = link.on(LinkEvent.PermissionResult("esp", granted = true, answered = true), attached(receiver()))
        assertEquals(LinkAction.Open("esp"), step.action)
    }

    @Test fun refusedPermissionFailsAtOnceAndOnlyARetryAsksAgain() {
        val link = supervisor()
        val env = attached(receiver(permitted = false))
        link.on(LinkEvent.Start, env)
        assertFailed(LinkFailure.PermissionDenied, link.on(LinkEvent.PermissionResult("esp", false, answered = true), env))
        assertNull(link.on(LinkEvent.Resumed, env).action)
        assertEquals(LinkAction.RequestPermission("esp"), link.on(LinkEvent.RetryRequested, env).action)
    }

    @Test fun anUnansweredPromptFailsAfterTheWindowAndIsRepeatedOnResume() {
        val link = supervisor()
        val env = attached(receiver(permitted = false))
        link.on(LinkEvent.Start, env)
        link.on(LinkEvent.PermissionResult("esp", false, answered = false), env)
        assertFailed(LinkFailure.PermissionDenied, link.pollUntil(30_000, env))
        assertEquals(LinkAction.RequestPermission("esp"), link.on(LinkEvent.Resumed, env).action)
    }

    @Test fun anExplicitForeignPickIsOpenedButNotFoughtOver() {
        val link = supervisor(requested = "stick")
        val env = attached(stick(), receiver())
        assertEquals(LinkAction.Open("stick"), link.on(LinkEvent.Start, env).action)
        assertFailed(LinkFailure.InterfaceBusy, link.fail(env, LinkFailure.InterfaceBusy))
    }

    @Test fun aBusyReceiverIsRetried() {
        val link = supervisor()
        val env = attached(receiver())
        link.on(LinkEvent.Start, env)
        assertTrue(link.fail(env, LinkFailure.InterfaceBusy).link is LinkState.Retry)
    }

    @Test fun afterGivingUpAReceiverAttachingStartsANewWindowButAStickDoesNot() {
        val link = supervisor()
        link.on(LinkEvent.Start, attached())
        link.pollUntil(30_000, attached())
        assertNull(link.on(LinkEvent.Attached("stick"), attached(stick())).timerMs)
        val step = link.plugIn("esp", attached(receiver()))
        assertEquals(LinkAction.Open("esp"), step.action)
        assertEquals(LinkState.Retry(LinkFailure.IoError, "IoError", 60_000), link.fail(attached(receiver())).link)
    }

    @Test fun resumeAndRetryReArmAFailedLink() {
        for (event in listOf(LinkEvent.Resumed, LinkEvent.RetryRequested)) {
            now = 0
            val link = supervisor()
            link.on(LinkEvent.Start, attached())
            link.pollUntil(30_000, attached())
            val step = link.on(event, attached())
            assertEquals(LinkState.WaitingForDevice, step.link)
            assertEquals(1_000L, step.timerMs)
        }
    }

    @Test fun anAutomaticStartLetsTheDeviceBoot() {
        val link = LinkSupervisor(ConnectionMode.USB, null, automatic = true) { now }
        val env = attached(receiver())
        val start = link.on(LinkEvent.Start, env)
        assertNull(start.action)
        assertEquals(LinkState.WaitingForDevice, start.link)
        assertEquals(1_000L, start.timerMs)
        // The Activity resuming must not cut the pause short.
        now = 400
        val resumed = link.on(LinkEvent.Resumed, env)
        assertNull(resumed.action)
        assertEquals(600L, resumed.timerMs)
        now = 1_000
        assertEquals(LinkAction.Open("esp"), link.on(LinkEvent.Timer, env).action)
    }

    @Test fun aReattachedDeviceBootsAgainEvenUnderTheSameName() {
        val link = supervisor()
        val env = attached(receiver())
        link.on(LinkEvent.Start, env)
        link.on(LinkEvent.Verified, env)
        now = 60_000
        link.on(LinkEvent.Detached("esp"), env)
        assertEquals(LinkAction.Open("esp"), link.plugIn("esp", env).action)
    }

    /** One round of the observed loop: opened, then gone from the bus a moment later. */
    private fun LinkSupervisor.bounce(env: LinkEnvironment): LinkStep {
        now += 300
        return on(LinkEvent.Detached("esp"), attached())
    }

    private fun LinkSupervisor.loopUntilGivenUp(env: LinkEnvironment): LinkStep {
        on(LinkEvent.Start, env)
        repeat(2) {
            assertEquals(LinkState.WaitingForDevice, bounce(env).link)
            assertEquals(LinkAction.Open("esp"), plugIn("esp", env).action)
        }
        return bounce(env)
    }

    @Test fun aDeviceThatKeepsResettingIsGivenUp() {
        val link = supervisor()
        val env = attached(receiver())
        val last = link.loopUntilGivenUp(env)
        assertEquals("device detached", last.close)
        assertFailed(LinkFailure.DeviceResetting, last)
        for (event in listOf(LinkEvent.Attached("esp"), LinkEvent.Resumed, LinkEvent.Timer)) {
            val step = link.on(event, env)
            assertNull(step.action)
            assertNull(step.link)
            assertNull(step.timerMs)
        }
    }

    @Test fun bouncingOnAfterGivingUpExtendsTheQuietPeriod() {
        val link = supervisor()
        val env = attached(receiver())
        link.loopUntilGivenUp(env)
        now += 9_000
        link.on(LinkEvent.Detached("esp"), attached())
        now += 9_000
        assertNull(link.on(LinkEvent.Attached("esp"), env).timerMs)
        now += 1_000
        assertEquals(LinkAction.Open("esp"), link.plugIn("esp", env).action)
    }

    @Test fun retryEndsTheResetBlockAtOnce() {
        val link = supervisor()
        val env = attached(receiver())
        link.loopUntilGivenUp(env)
        now += 2_000
        link.on(LinkEvent.RetryRequested, env)
        now += 1_000
        assertEquals(LinkAction.Open("esp"), link.on(LinkEvent.Timer, env).action)
    }

    @Test fun unpluggingLongAfterOpeningIsNotCountedAsAReset() {
        val link = supervisor()
        val env = attached(receiver())
        link.on(LinkEvent.Start, env)
        repeat(4) {
            link.on(LinkEvent.Opened, env)
            now += 4_000
            assertEquals(LinkState.WaitingForDevice, link.on(LinkEvent.Detached("esp"), attached()).link)
            link.plugIn("esp", env)
        }
    }

    @Test fun aVerifiedReceiverResetsTheCount() {
        val link = supervisor()
        val env = attached(receiver())
        link.on(LinkEvent.Start, env)
        repeat(2) {
            link.bounce(env)
            link.plugIn("esp", env)
        }
        link.on(LinkEvent.Verified, env)
        link.bounce(env)
        assertEquals(LinkAction.Open("esp"), link.plugIn("esp", env).action)
        assertEquals(LinkState.WaitingForDevice, link.bounce(env).link)
    }

    @Test fun resumeDoesNotDisturbAVerifiedLink() {
        val link = supervisor()
        link.on(LinkEvent.Start, attached(receiver()))
        link.on(LinkEvent.Verified, attached(receiver()))
        for (event in listOf(LinkEvent.Resumed, LinkEvent.RetryRequested, LinkEvent.Attached("esp"))) {
            val step = link.on(event, attached(receiver()))
            assertNull(step.action)
            assertNull(step.link)
            assertNull(step.timerMs)
        }
    }

    @Test fun anUnchangedPollIsNotLoggedAgain() {
        val link = supervisor()
        assertNotNull(link.on(LinkEvent.Start, attached()).note)
        now += 1_000
        assertNull(link.on(LinkEvent.Timer, attached()).note)
    }

    @Test fun bluetoothWithoutPermissionWaitsThenFails() {
        val link = supervisor(mode = ConnectionMode.BLUETOOTH)
        val env = LinkEnvironment(bluetoothPermitted = false)
        assertEquals(LinkState.WaitingForPermission(), link.on(LinkEvent.Start, env).link)
        assertFailed(LinkFailure.PermissionDenied, link.pollUntil(30_000, env))
        assertEquals(LinkAction.Open(null), link.on(LinkEvent.Resumed, LinkEnvironment()).action)
    }

    @Test fun configuredIntervalAndPeriodReplaceTheDefaults() {
        val link = LinkSupervisor(ConnectionMode.USB, null, pollMs = 5_000L, giveUpMs = 60_000L) { now }
        val env = attached(stick())
        assertEquals(5_000L, link.on(LinkEvent.Start, env).timerMs)
        now += 59_000
        assertEquals(LinkState.WaitingForDevice, link.on(LinkEvent.Timer, env).link)
        now += 1_000
        assertFailed(LinkFailure.NoDevice, link.on(LinkEvent.Timer, env))
    }

    @Test fun neverGivingUpKeepsRetryingWithoutADeadline() {
        val link = LinkSupervisor(ConnectionMode.USB, null, giveUpMs = null) { now }
        val env = attached(receiver())
        link.on(LinkEvent.Start, env)
        assertEquals(LinkState.Retry(LinkFailure.OpenDenied, "OpenDenied", null), link.fail(env, LinkFailure.OpenDenied).link)
        now += 3_600_000
        val step = link.on(LinkEvent.Timer, env)
        assertEquals(LinkAction.Open("esp"), step.action)
        assertEquals(1_000L, step.timerMs)
    }
}
