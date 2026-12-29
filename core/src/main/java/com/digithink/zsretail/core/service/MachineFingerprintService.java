package com.digithink.zsretail.core.service;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.service.HardwareReader.ReadFailed;

/**
 * The ID of the machine this application runs on ({@link MachineId}: its hardware only, since 3.13.0), read at the start and kept in memory.
 * <p>
 * <b>A failed read is not a value.</b> When the PC starts, Windows may not answer yet: the read is tried again, during the start (60 seconds
 * in all, never more), then in the background until it answers. Meanwhile there is no ID ({@link State#NOT_READ}), never another one, and
 * nobody may conclude from it that the machine is not the licence's. A value that proves nothing (and so an ID made with the disk, or none) is
 * believed only when two reads in a row say the same.
 * <p>
 * <b>An ID that is not the one of the licence in place is read again</b> ({@link #licenceIs}), every minute, for as long as they differ: a
 * Windows that answered badly once gives the right ID at a later read and the application goes on by itself, without a restart. A really
 * different machine gives the same other ID at each read and stays refused.
 */
@Service
public class MachineFingerprintService {

	public enum State {
		/** The ID is known. */
		READ,
		/** Windows did not answer (yet): nothing is known, tried again in the background. */
		NOT_READ,
		/** Windows answered, twice the same: no value of this PC proves anything, it cannot have an ID. */
		UNUSABLE
	}

	private static final Logger log = LoggerFactory.getLogger(MachineFingerprintService.class);

	private static final int TRIES_AT_START = 3;
	private static final Duration ONE_READ = Duration.ofSeconds(20);
	/** In the background nobody waits: a slow Windows has the time to answer. */
	private static final Duration ONE_READ_LATER = Duration.ofSeconds(60);
	private static final Duration LONGEST_PAUSE = Duration.ofMinutes(10);
	/** A read that is not the one of the start has no limit but the one of each question to Windows. */
	private static final long NO_LIMIT = Long.MAX_VALUE;

	/** The hardware does not change under a running Java: read once for every application of this one. */
	private static final AtomicReference<MachineId> OF_THIS_JAVA = new AtomicReference<>();

	private final HardwareReader reader;
	private final AtomicReference<MachineId> known;
	private final Duration pause;
	private final Duration startLimit;
	private final Duration again;
	/** Its one thread is made at the first read it is given: none on a PC that answers at the start with the ID of its licence. */
	private final ScheduledExecutorService background = Executors.newSingleThreadScheduledExecutor(task -> {
		Thread thread = new Thread(task, "machine-id");
		thread.setDaemon(true);
		return thread;
	});

	private volatile State state = State.NOT_READ;
	/** The ID the licence in place was made for, null without one. */
	private volatile String licenceId;
	/** The reads of every minute are going on. */
	private final AtomicBoolean readingAgain = new AtomicBoolean();

	@Autowired
	public MachineFingerprintService() {
		this(new HardwareReader(), OF_THIS_JAVA, Duration.ofSeconds(5), Duration.ofSeconds(60), Duration.ofMinutes(1));
	}

	/**
	 * {@code pause}: between two reads. {@code startLimit}: the whole reading of the start, its pauses included. {@code again}: between two
	 * reads while the ID is not the one of the licence in place.
	 */
	MachineFingerprintService(HardwareReader reader, AtomicReference<MachineId> known, Duration pause, Duration startLimit, Duration again) {
		this.reader = reader;
		this.known = known;
		this.pause = pause;
		this.startLimit = startLimit;
		this.again = again;
	}

	/** The start of the application waits for this, never longer than the limit: what is not read by then is read in the background. */
	@PostConstruct
	void init() {
		long until = System.nanoTime() + startLimit.toNanos();
		for (int i = 0; i < TRIES_AT_START && state == State.NOT_READ && left(until) > 0; i++) {
			if (i > 0 && !sleep(until)) {
				break;
			}
			read(ONE_READ, until);
		}
		if (state != State.READ) {
			later(pause.multipliedBy(3));
		}
	}

	@PreDestroy
	void stop() {
		background.shutdownNow();
	}

	private void later(Duration wait) {
		schedule(() -> {
			if (read(ONE_READ_LATER, NO_LIMIT) != State.READ) {
				Duration twice = wait.multipliedBy(2);
				later(twice.compareTo(LONGEST_PAUSE) > 0 ? LONGEST_PAUSE : twice);
			}
		}, wait);
	}

	private void schedule(Runnable read, Duration wait) {
		try {
			background.schedule(read, wait.toMillis(), TimeUnit.MILLISECONDS);
		} catch (RejectedExecutionException e) {
			log.debug("Machine ID: the application stops, no other read");
		}
	}

	/** The ID, or null while it is not known: then {@link #getState} says why. */
	public String getInstallationId() {
		MachineId machine = known.get();
		return machine == null ? null : machine.getValue();
	}

	/** The ID and what it is made of, or null while it is not known. */
	public MachineId getMachine() {
		return known.get();
	}

	public State getState() {
		return known.get() != null ? State.READ : state;
	}

	/** One more read now when the ID is not known: who uploads a licence is waiting for it. */
	public State readNow() {
		return getState() == State.READ ? State.READ : read(ONE_READ, NO_LIMIT);
	}

	/**
	 * The licence in place, its signature checked, was made for this ID (null: there is none). Said at each look at the licence, so it costs
	 * nothing and waits for nothing. When the ID read here is another one, the hardware is read again every minute until they are the same:
	 * whoever asks for the ID meanwhile gets the last one read.
	 */
	public void licenceIs(String id) {
		licenceId = id;
		if (differs() && readingAgain.compareAndSet(false, true)) {
			log.warn("Machine ID: the licence in place was made for {}..., this machine says {}...; the hardware is read again every {} s, a right"
					+ " answer and the licence is valid without a restart", start(id), start(getInstallationId()), again.getSeconds());
			schedule(this::readAgain, again);
		}
	}

	/** An ID was read, there is a licence, and it was made for another ID. */
	private boolean differs() {
		String machine = getInstallationId();
		String licence = licenceId;
		return machine != null && licence != null && !machine.equalsIgnoreCase(licence);
	}

	private void readAgain() {
		if (differs()) {
			lookAgain();
		}
		if (differs()) {
			schedule(this::readAgain, again);
		} else {
			readingAgain.set(false);
		}
	}

	/** One more read of a machine that has an ID: another answer takes its place, a failed read or no usable value changes nothing. */
	private synchronized void lookAgain() {
		MachineId before = known.get();
		try {
			MachineId machine = look(ONE_READ_LATER, NO_LIMIT);
			if (machine == null) {
				log.debug("Machine ID: read again, no usable value this time; {}... is kept", start(before.getValue()));
			} else if (machine.getValue().equals(before.getValue())) {
				log.debug("Machine ID: read again, the same: {}...", start(before.getValue()));
			} else {
				known.set(machine);
				log.warn("Machine ID: read again, it is {}..., made of {} (before: {}..., made of {})", start(machine.getValue()), machine.getSources(),
						start(before.getValue()), before.getSources());
			}
		} catch (ReadFailed e) {
			log.debug("Machine ID: read again, the hardware could not be read; {}... is kept. {}", start(before.getValue()), e.getMessage());
		}
	}

	private static String start(String id) {
		return id == null ? null : id.substring(0, Math.min(8, id.length()));
	}

	private synchronized State read(Duration timeout, long until) {
		if (known.get() != null) {
			return state = State.READ;
		}
		try {
			MachineId machine = look(timeout, until);
			if (machine == null) {
				state = State.UNUSABLE;
				log.error("Machine ID: this PC gives no usable UUID, motherboard serial nor system disk serial. No licence can be made for it.");
			} else {
				known.set(machine);
				state = State.READ;
				log.info("Machine ID: {}..., made of {}", start(machine.getValue()), machine.getSources());
			}
		} catch (ReadFailed e) {
			// An earlier UNUSABLE stays: it was read twice
			log.warn("Machine ID: the hardware could not be read, tried again later; a valid licence is not stopped by it. {}", e.getMessage());
		}
		return state;
	}

	private MachineId look(Duration timeout, long until) throws ReadFailed {
		MachineId first = lookOnce(timeout, until);
		if (first != null && first.getDiskSerial() == null && first.getSources().size() == 2) {
			return first;
		}
		// A value is missing or proves nothing. Windows still starting may answer that too: asked again
		if (!sleep(until)) {
			throw new ReadFailed("stopped while reading");
		}
		MachineId second = lookOnce(timeout, until);
		if (!(first == null ? second == null : second != null && first.getValue().equals(second.getValue()))) {
			throw new ReadFailed("two reads in a row do not say the same");
		}
		return second;
	}

	private MachineId lookOnce(Duration timeout, long until) throws ReadFailed {
		HardwareReader.Firmware firmware = reader.firmware(within(timeout, until));
		java.util.List<String> disks = MachineId.needsDisk(firmware.uuids, firmware.boards) ? reader.systemDisk(within(timeout, until))
				: java.util.Collections.emptyList();
		return MachineId.of(firmware.uuids, firmware.boards, disks);
	}

	/** The time one question to Windows may take: its own, or what is left of the start when that is less. */
	private Duration within(Duration timeout, long until) throws ReadFailed {
		long left = left(until);
		if (left <= 0) {
			throw new ReadFailed("the start waits no longer than " + startLimit.getSeconds() + " s for Windows, the read goes on in the background");
		}
		return left < timeout.toNanos() ? Duration.ofNanos(left) : timeout;
	}

	private static long left(long until) {
		return until == NO_LIMIT ? Long.MAX_VALUE : until - System.nanoTime();
	}

	/** The pause between two reads, cut at the limit of the start. False: stopped meanwhile. */
	private boolean sleep(long until) {
		try {
			Thread.sleep(Math.max(0, Math.min(pause.toMillis(), left(until) / 1_000_000)));
			return true;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}
}
