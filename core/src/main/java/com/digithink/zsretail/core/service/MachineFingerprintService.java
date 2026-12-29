package com.digithink.zsretail.core.service;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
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
 * <b>A failed read is not a value.</b> When the PC starts, Windows may not answer yet: the read is tried again, a few times during the start,
 * then in the background until it answers. Meanwhile there is no ID ({@link State#NOT_READ}), never another one, and nobody may conclude from
 * it that the machine is not the licence's. A value that proves nothing (and so an ID made with the disk, or none) is believed only
 * when two reads in a row say the same.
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

	/** The hardware does not change under a running Java: read once for every application of this one. */
	private static final AtomicReference<MachineId> OF_THIS_JAVA = new AtomicReference<>();

	private final HardwareReader reader;
	private final AtomicReference<MachineId> known;
	private final Duration pause;

	private volatile State state = State.NOT_READ;
	private volatile ScheduledExecutorService background;

	@Autowired
	public MachineFingerprintService() {
		this(new HardwareReader(), OF_THIS_JAVA, Duration.ofSeconds(5));
	}

	/** {@code pause}: between two reads. */
	MachineFingerprintService(HardwareReader reader, AtomicReference<MachineId> known, Duration pause) {
		this.reader = reader;
		this.known = known;
		this.pause = pause;
	}

	@PostConstruct
	void init() {
		for (int i = 0; i < TRIES_AT_START && state == State.NOT_READ; i++) {
			if (i > 0 && !sleep()) {
				break;
			}
			read(ONE_READ);
		}
		if (state != State.READ) {
			background = Executors.newSingleThreadScheduledExecutor(task -> {
				Thread thread = new Thread(task, "machine-id");
				thread.setDaemon(true);
				return thread;
			});
			later(pause.multipliedBy(3));
		}
	}

	@PreDestroy
	void stop() {
		if (background != null) {
			background.shutdownNow();
		}
	}

	private void later(Duration wait) {
		try {
			background.schedule(() -> {
				if (read(ONE_READ_LATER) != State.READ) {
					Duration twice = wait.multipliedBy(2);
					later(twice.compareTo(LONGEST_PAUSE) > 0 ? LONGEST_PAUSE : twice);
				}
			}, wait.toMillis(), TimeUnit.MILLISECONDS);
		} catch (java.util.concurrent.RejectedExecutionException e) {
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
		return getState() == State.READ ? State.READ : read(ONE_READ);
	}

	private synchronized State read(Duration timeout) {
		if (known.get() != null) {
			return state = State.READ;
		}
		try {
			MachineId machine = look(timeout);
			if (machine == null) {
				state = State.UNUSABLE;
				log.error("Machine ID: this PC gives no usable UUID, motherboard serial nor system disk serial. No licence can be made for it.");
			} else {
				known.set(machine);
				state = State.READ;
				log.info("Machine ID: {}..., made of {}", machine.getValue().substring(0, 8), machine.getSources());
			}
		} catch (ReadFailed e) {
			// An earlier UNUSABLE stays: it was read twice
			log.warn("Machine ID: the hardware could not be read, tried again later; a valid licence is not stopped by it. {}", e.getMessage());
		}
		return state;
	}

	private MachineId look(Duration timeout) throws ReadFailed {
		MachineId first = lookOnce(timeout);
		if (first != null && first.getDiskSerial() == null && first.getSources().size() == 2) {
			return first;
		}
		// A value is missing or proves nothing. Windows still starting may answer that too: asked again
		if (!sleep()) {
			throw new ReadFailed("stopped while reading");
		}
		MachineId second = lookOnce(timeout);
		if (!(first == null ? second == null : second != null && first.getValue().equals(second.getValue()))) {
			throw new ReadFailed("two reads in a row do not say the same");
		}
		return second;
	}

	private MachineId lookOnce(Duration timeout) throws ReadFailed {
		HardwareReader.Firmware firmware = reader.firmware(timeout);
		java.util.List<String> disks = MachineId.needsDisk(firmware.uuids, firmware.boards) ? reader.systemDisk(timeout) : java.util.Collections.emptyList();
		return MachineId.of(firmware.uuids, firmware.boards, disks);
	}

	private boolean sleep() {
		try {
			Thread.sleep(pause.toMillis());
			return true;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}
}
