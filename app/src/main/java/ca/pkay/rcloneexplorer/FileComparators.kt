package ca.pkay.rcloneexplorer

import ca.pkay.rcloneexplorer.Items.FileItem
import java.io.File

object FileComparators {

    class SortAlphaDescending : Comparator<FileItem> {
        override fun compare(fileItem: FileItem, t1: FileItem): Int {
            if (fileItem.isDir && !t1.isDir) return -1
            if (!fileItem.isDir && t1.isDir) return 1
            return t1.name.lowercase().compareTo(fileItem.name.lowercase())
        }
    }

    class SortAlphaAscending : Comparator<FileItem> {
        override fun compare(fileItem: FileItem, t1: FileItem): Int {
            if (fileItem.isDir && !t1.isDir) return -1
            if (!fileItem.isDir && t1.isDir) return 1
            return fileItem.name.lowercase().compareTo(t1.name.lowercase())
        }
    }

    class SortSizeDescending : Comparator<FileItem> {
        override fun compare(fileItem: FileItem, t1: FileItem): Int {
            if (fileItem.isDir && !t1.isDir) return -1
            if (!fileItem.isDir && t1.isDir) return 1
            if (fileItem.isDir && t1.isDir) return fileItem.name.compareTo(t1.name)
            return t1.size.compareTo(fileItem.size)
        }
    }

    class SortSizeAscending : Comparator<FileItem> {
        override fun compare(fileItem: FileItem, t1: FileItem): Int {
            if (fileItem.isDir && !t1.isDir) return -1
            if (!fileItem.isDir && t1.isDir) return 1
            if (fileItem.isDir && t1.isDir) return fileItem.name.compareTo(t1.name)
            return fileItem.size.compareTo(t1.size)
        }
    }

    class SortModTimeDescending : Comparator<FileItem> {
        override fun compare(fileItem: FileItem, t1: FileItem): Int {
            if (fileItem.isDir && !t1.isDir) return -1
            if (!fileItem.isDir && t1.isDir) return 1
            return t1.modTime.compareTo(fileItem.modTime)
        }
    }

    class SortModTimeAscending : Comparator<FileItem> {
        override fun compare(fileItem: FileItem, t1: FileItem): Int {
            if (fileItem.isDir && !t1.isDir) return -1
            if (!fileItem.isDir && t1.isDir) return 1
            return fileItem.modTime.compareTo(t1.modTime)
        }
    }

    class SortFileAlphaDescending : Comparator<File> {
        override fun compare(file: File, t1: File): Int {
            if (file.isDirectory && !t1.isDirectory) return -1
            if (!file.isDirectory && t1.isDirectory) return 1
            return t1.name.lowercase().compareTo(file.name.lowercase())
        }
    }

    class SortFileAlphaAscending : Comparator<File> {
        override fun compare(o1: File, o2: File): Int {
            if (o1.isDirectory && !o2.isDirectory) return -1
            if (!o1.isDirectory && o2.isDirectory) return 1
            return o1.name.lowercase().compareTo(o2.name.lowercase())
        }
    }

    class SortFileSizeDescending : Comparator<File> {
        override fun compare(o1: File, o2: File): Int {
            if (o1.isDirectory && !o2.isDirectory) return -1
            if (!o1.isDirectory && o2.isDirectory) return 1
            if (o1.isDirectory && o2.isDirectory) {
                return o1.name.lowercase().compareTo(o2.name.lowercase())
            }
            return o2.length().compareTo(o1.length())
        }
    }

    class SortFileSizeAscending : Comparator<File> {
        override fun compare(o1: File, o2: File): Int {
            if (o1.isDirectory && !o2.isDirectory) return -1
            if (!o1.isDirectory && o2.isDirectory) return 1
            if (o1.isDirectory && o2.isDirectory) {
                return o1.name.lowercase().compareTo(o2.name.lowercase())
            }
            return o1.length().compareTo(o2.length())
        }
    }

    class SortFileModTimeDescending : Comparator<File> {
        override fun compare(o1: File, o2: File): Int {
            if (o1.isDirectory && !o2.isDirectory) return -1
            if (!o1.isDirectory && o2.isDirectory) return 1
            return o2.lastModified().compareTo(o1.lastModified())
        }
    }

    class SortFileModTimeAscending : Comparator<File> {
        override fun compare(o1: File, o2: File): Int {
            if (o1.isDirectory && !o2.isDirectory) return -1
            if (!o1.isDirectory && o2.isDirectory) return 1
            return o1.lastModified().compareTo(o2.lastModified())
        }
    }
}
