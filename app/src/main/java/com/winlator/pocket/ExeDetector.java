package com.winlator.pocket;

import com.winlator.win32.PEParser;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Finds the .exe that most likely starts the game inside an imported game folder.
 * Installers, uninstallers, redistributables, crash reporters and editors are pushed to the bottom.
 */
public class ExeDetector {
    private static final int MAX_DEPTH = 4;
    private static final int MAX_FILES = 4000;

    private static final String[] BAD_NAME_WORDS = {
        "unins", "uninst", "setup", "install", "instal", "vcredist", "vc_redist", "dxsetup", "dxwebsetup",
        "directx", "dotnet", "netfx", "ndp4", "physx", "oalinst", "crash", "bugreport", "errorreport",
        "reporter", "updater", "autoupdate", "regsvr", "cleanup", "repair", "register", "activation",
        "worldedit", "editor", "hammer", "dedicated", "hlds", "server", "benchmark", "touchup",
        "dxdiag", "unwise", "remove", "isuninst", "_isdel", "createdump", "unitycrashhandler"
    };

    private static final String[] WEAK_NAME_WORDS = {"config", "settings", "options", "launcher", "autorun", "readme", "manual", "patch", "tool"};

    private static final String[] BAD_DIR_WORDS = {
        "redist", "directx", "_commonredist", "dotnet", "vcredist", "support", "installer", "__installer",
        "tools", "sdk", "eax", "physx", "manual", "docs", "extras"
    };

    public static class Candidate implements Comparable<Candidate> {
        public final File file;
        public final String relativePath;
        public int score;

        Candidate(File file, String relativePath) {
            this.file = file;
            this.relativePath = relativePath;
        }

        @Override
        public int compareTo(Candidate other) {
            if (other.score != score) return Integer.compare(other.score, score);
            return relativePath.compareToIgnoreCase(other.relativePath);
        }

        @Override
        public String toString() {
            return relativePath;
        }
    }

    /** Returns every .exe under gameDir, best candidate first. */
    public static List<Candidate> findCandidates(File gameDir, GenreDetector genreDetector) {
        ArrayList<Candidate> candidates = new ArrayList<>();
        collect(gameDir, "", 0, candidates, new int[]{0});
        if (candidates.isEmpty()) return candidates;

        String folderKey = normalize(gameDir.getName());
        long largestSize = 0;
        for (Candidate candidate : candidates) largestSize = Math.max(largestSize, candidate.file.length());

        for (Candidate candidate : candidates) {
            String name = candidate.file.getName().toLowerCase(Locale.ENGLISH);
            String baseName = name.substring(0, name.length() - 4);
            String nameKey = normalize(baseName);
            String dirPath = candidate.relativePath.toLowerCase(Locale.ENGLISH);
            int depth = countChar(candidate.relativePath, '/');
            long size = candidate.file.length();
            int score = 0;

            for (String word : BAD_NAME_WORDS) if (name.contains(word)) { score -= 100; break; }
            for (String word : WEAK_NAME_WORDS) if (name.contains(word)) { score -= 25; break; }

            if (depth > 0) {
                String parentPath = dirPath.substring(0, dirPath.lastIndexOf('/') + 1);
                for (String word : BAD_DIR_WORDS) if (parentPath.contains(word)) { score -= 60; break; }
            }

            score += depth == 0 ? 20 : (depth == 1 ? 10 : 0);

            if (!nameKey.isEmpty() && !folderKey.isEmpty() && (folderKey.contains(nameKey) || nameKey.contains(folderKey))) score += 40;
            if (genreDetector != null && genreDetector.isKnownMainExe(name)) score += 60;
            if (baseName.equals("game") || baseName.equals("start") || baseName.equals("play")) score += 10;

            if (size < 64 * 1024) score -= 20;
            if (largestSize > 0) score += (int)(25 * ((double)size / largestSize));

            candidate.score = score;
        }

        Collections.sort(candidates);

        // Check the version info of the top few only; parsing every exe would be slow on big folders.
        int checked = 0;
        for (Candidate candidate : candidates) {
            if (checked++ >= 5) break;
            PEParser.FileVersionInfo info = safeVersionInfo(candidate.file);
            if (info == null) continue;
            String description = (info.FileDescription + " " + info.ProductName + " " + info.InternalName).toLowerCase(Locale.ENGLISH);
            if (description.contains("setup") || description.contains("install") || description.contains("redistributable") ||
                description.contains("uninstall") || description.contains("crash")) {
                candidate.score -= 100;
            }
            else if (!info.ProductName.isEmpty()) candidate.score += 5;
        }

        Collections.sort(candidates);
        return candidates;
    }

    public static PEParser.FileVersionInfo safeVersionInfo(File exeFile) {
        try {
            return PEParser.getFileVersionInfo(exeFile);
        }
        catch (Throwable e) {
            return null;
        }
    }

    private static void collect(File dir, String relativeDir, int depth, List<Candidate> out, int[] fileCount) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (++fileCount[0] > MAX_FILES) return;
            String relativePath = relativeDir + file.getName();
            if (file.isDirectory()) {
                if (depth < MAX_DEPTH) collect(file, relativePath + "/", depth + 1, out, fileCount);
            }
            else if (file.getName().toLowerCase(Locale.ENGLISH).endsWith(".exe")) {
                out.add(new Candidate(file, relativePath));
            }
        }
    }

    static String normalize(String text) {
        return text.toLowerCase(Locale.ENGLISH).replaceAll("[^a-z0-9]", "");
    }

    private static int countChar(String text, char c) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) == c) count++;
        return count;
    }
}
