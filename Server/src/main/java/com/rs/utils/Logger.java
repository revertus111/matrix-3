package com.rs.utils;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.Calendar;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import com.rs.Settings;

public final class Logger {

	private static final File PRESET_MAP_LOG = new File("data/logs/presets/preset-map.txt");
	private static BufferedWriter globallogs;

	static {
		try {
			if (!Settings.DEBUG) {
				Calendar c = Calendar.getInstance();
				Path directory = Files.createDirectories(Paths.get("data", "logs", "global"));
				globallogs = new BufferedWriter(new FileWriter(directory.resolve("log." + ((c.get(Calendar.MONTH)) + 1) + "." + c.get(Calendar.DATE) + "." + c.get(Calendar.YEAR) + "." + Settings.WORLD_ID + ".txt").toFile(), true));
			}
		} catch (IOException e) {
			// A release server must not advertise readiness with a null login log.
			throw new ExceptionInInitializerError(e);
		}
	}

	public static synchronized void globalLog(String ip, String name, Object o) {
		try {
			if (!Settings.DEBUG) {
				globallogs.write(Thread.currentThread().getName() + ", " + "[" + Utils.currentTime("hh:mm:ss z") + "]" + "" + name + " - " + ip + " [ " + o + " ]");
				globallogs.newLine();
				globallogs.flush();
			}
		} catch (IOException e) {
			e.printStackTrace();
		}
	}

	public static void handle(Throwable throwable) {
		System.out.println("ERROR! THREAD NAME: " + Thread.currentThread().getName());
		throwable.printStackTrace();
	}

	public static void log(Class<?> classInstance, Object message) {
		log(classInstance.getSimpleName(), message);
	}

	public static void log(Object classInstance, Object message) {
		log(classInstance.getClass().getSimpleName(), message);
	}

	public static void log(String className, Object message) {
		String text = "[" + className + "]" + " " + message.toString();
		System.out.println(text);
		if (text.contains("[PRESET-MAP]"))
			writePresetMapLog(text);
	}

	private static synchronized void writePresetMapLog(String text) {
		BufferedWriter writer = null;
		try {
			File parent = PRESET_MAP_LOG.getParentFile();
			if (parent != null && !parent.exists())
				parent.mkdirs();
			writer = new BufferedWriter(new FileWriter(PRESET_MAP_LOG, true));
			writer.write(text);
			writer.newLine();
			writer.flush();
		} catch (IOException e) {
			System.err.println("Unable to write preset mapper log: " + e.getMessage());
		} finally {
			if (writer != null) {
				try {
					writer.close();
				} catch (IOException e) {
					System.err.println("Unable to close preset mapper log: " + e.getMessage());
				}
			}
		}
	}

}
