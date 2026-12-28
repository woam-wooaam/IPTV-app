package fr.moniptv;
final class Quality { static volatile long speed; static volatile int max = 1; static int recordingHeight() { return 1080; } static long recordingSpeed() { return speed; } static int downloads() { return max; } }
