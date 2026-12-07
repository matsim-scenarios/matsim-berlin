package org.matsim.run.atap.patched;

import java.util.ArrayList;
import java.util.List;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.ActivityEndEvent;
import org.matsim.api.core.v01.events.ActivityStartEvent;
import org.matsim.api.core.v01.events.Event;
import org.matsim.api.core.v01.events.PersonMoneyEvent;
import org.matsim.api.core.v01.events.PersonScoreEvent;
import org.matsim.api.core.v01.events.PersonStuckEvent;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.events.handler.EventHandler;
import org.matsim.core.router.StageActivityTypeIdentifier;

/**
 * Holds back the events of one emulated person and, on a day that runs past the simulation end, passes on only what
 * dsim scores.
 * <p>
 * dsim ({@code BackpackPlan.handleStuck}, {@code EndOfDayScoring}): the stuck penalty, then the complete trips of the
 * experienced plan. The leg or activity in progress at the end is dropped, and with it the trip into it; without any
 * complete trip only the penalty is left. An activity enters the experienced plan when it ends, so the scored part is
 * everything up to the end of the last main activity that was reached (not the first activity) and left before the
 * end. dsim processes nothing at the end time itself: an activity ending at exactly 36:00 (where TimeAllocationMutator
 * caps end times) never ends there, so the cut is strict.
 * Core event scoring, which the emulator feeds, would instead score the legs completed so far and close the open
 * activity, so stretching a stuck day towards the end would pay in emulation but not in dsim.
 * <p>
 * Money and score events are passed on in any case (dsim replays all of them).
 * <p>
 * Not in the contrib; used by this package's {@link PlanEmulator}. <b>General patch</b> for the contrib (dsim
 * support); whether dsim should score stuck days this way is a question for dsim.
 */
final class DsimStuckBuffer implements EventsManager {

	private final EventsManager delegate;
	private final List<Event> events = new ArrayList<>();

	DsimStuckBuffer(final EventsManager delegate) {
		this.delegate = delegate;
	}

	void flush(final boolean stuck, final double endTime_s, final Id<Person> personId) {
		if (!stuck) {
			for (Event e : this.events) {
				this.delegate.processEvent(e);
			}
			this.events.clear();
			return;
		}
		int last = -1;
		boolean reachedMainActivity = false;
		for (int i = 0; i < this.events.size(); i++) {
			final Event e = this.events.get(i);
			if (e instanceof ActivityStartEvent s && !StageActivityTypeIdentifier.isStageActivity(s.getActType())
					&& s.getTime() < endTime_s) {
				reachedMainActivity = true;
			} else if (e instanceof ActivityEndEvent a && reachedMainActivity
					&& !StageActivityTypeIdentifier.isStageActivity(a.getActType()) && a.getTime() < endTime_s) {
				last = i;
			}
		}
		for (int i = 0; i < this.events.size(); i++) {
			final Event e = this.events.get(i);
			if (i <= last || e instanceof PersonMoneyEvent || e instanceof PersonScoreEvent) {
				this.delegate.processEvent(e);
			}
		}
		this.delegate.processEvent(new PersonStuckEvent(endTime_s, personId, null, null));
		this.events.clear();
	}

	@Override
	public void processEvent(final Event event) {
		this.events.add(event);
	}

	@Override
	public void addHandler(final EventHandler handler) {
		this.delegate.addHandler(handler);
	}

	@Override
	public void removeHandler(final EventHandler handler) {
		this.delegate.removeHandler(handler);
	}

	@Override
	public void resetHandlers(final int iteration) {
		this.delegate.resetHandlers(iteration);
	}

	@Override
	public void initProcessing() {
		this.delegate.initProcessing();
	}

	@Override
	public void afterSimStep(final double time) {
		this.delegate.afterSimStep(time);
	}

	@Override
	public void finishProcessing() {
		this.delegate.finishProcessing();
	}
}
