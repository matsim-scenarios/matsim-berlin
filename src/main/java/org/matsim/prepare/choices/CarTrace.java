package org.matsim.prepare.choices;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.*;
import org.matsim.api.core.v01.events.handler.*;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.router.util.TravelTime;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.vehicles.Vehicle;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Experiment code, not in the tree (2026-11-19, experiment 2026-11-17-atap-smoke-v8pre-1pct). Records car traffic
 * events as CSV rows (type, time, person, vehicle, link, mode, tt): the qsim's when registered as an events handler for
 * the mobsim, the emulator's when passed to EmulationEngine.emulate (several emulation threads, hence synchronized).
 * Departures and arrivals only for legs of mode car. tt: on link entries, the car TravelTime's value at the entry time
 * (the bin the emulator would read). The emulator's vehicle id is the person id, the qsim's the person's car.
 */
public final class CarTrace implements PersonDepartureEventHandler, PersonArrivalEventHandler, VehicleEntersTrafficEventHandler,
	VehicleLeavesTrafficEventHandler, LinkEnterEventHandler, LinkLeaveEventHandler, PersonStuckEventHandler {

	private record Row(String type, double time, Id<Person> person, Id<Vehicle> vehicle, Id<Link> link, String mode) {
	}

	private final List<Row> rows = new ArrayList<>();
	private final Set<Id<Person>> stuck;

	public CarTrace(Set<Id<Person>> stuck) {
		this.stuck = stuck;
	}

	private synchronized void add(String type, double time, Id<Person> person, Id<Vehicle> vehicle, Id<Link> link, String mode) {
		rows.add(new Row(type, time, person, vehicle, link, mode));
	}

	@Override
	public void reset(int iteration) {
	}

	@Override
	public void handleEvent(PersonDepartureEvent e) {
		if ("car".equals(e.getLegMode()))
			add("dep", e.getTime(), e.getPersonId(), null, e.getLinkId(), e.getLegMode());
	}

	@Override
	public void handleEvent(PersonArrivalEvent e) {
		if ("car".equals(e.getLegMode()))
			add("arr", e.getTime(), e.getPersonId(), null, e.getLinkId(), e.getLegMode());
	}

	@Override
	public void handleEvent(VehicleEntersTrafficEvent e) {
		add("entersTraffic", e.getTime(), e.getPersonId(), e.getVehicleId(), e.getLinkId(), e.getNetworkMode());
	}

	@Override
	public void handleEvent(VehicleLeavesTrafficEvent e) {
		add("leavesTraffic", e.getTime(), e.getPersonId(), e.getVehicleId(), e.getLinkId(), e.getNetworkMode());
	}

	@Override
	public void handleEvent(LinkEnterEvent e) {
		add("enter", e.getTime(), null, e.getVehicleId(), e.getLinkId(), null);
	}

	@Override
	public void handleEvent(LinkLeaveEvent e) {
		add("leave", e.getTime(), null, e.getVehicleId(), e.getLinkId(), null);
	}

	@Override
	public void handleEvent(PersonStuckEvent e) {
		if (stuck != null)
			stuck.add(e.getPersonId());
		add("stuck", e.getTime(), e.getPersonId(), null, e.getLinkId(), e.getLegMode());
	}

	public synchronized void write(String file, TravelTime carTravelTime, Network network) {
		try (BufferedWriter w = IOUtils.getBufferedWriter(file)) {
			w.write("type,time,person,vehicle,link,mode,tt\n");
			for (Row r : rows) {
				String tt = "";
				if ("enter".equals(r.type) && carTravelTime != null) {
					Link l = network.getLinks().get(r.link);
					if (l != null)
						tt = Double.toString(carTravelTime.getLinkTravelTime(l, r.time, null, null));
				}
				w.write(r.type + "," + r.time + "," + (r.person == null ? "" : r.person) + "," + (r.vehicle == null ? "" : r.vehicle) + ","
					+ (r.link == null ? "" : r.link) + "," + (r.mode == null ? "" : r.mode) + "," + tt + "\n");
			}
		} catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}
}
