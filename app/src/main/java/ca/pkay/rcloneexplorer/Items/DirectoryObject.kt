package ca.pkay.rcloneexplorer.Items

class DirectoryObject {
    private var currentDir: String = ""
    private var directoryContent: MutableList<FileItem> = ArrayList()
    private val directoryCache: MutableMap<String, List<FileItem>> = HashMap()
    private val directoryValidity: MutableMap<String, Long> = HashMap()

    @Synchronized
    fun set(path: String, content: List<FileItem>) {
        currentDir = path
        directoryContent = ArrayList(content)
        directoryCache[path] = ArrayList(directoryContent)
        directoryValidity[path] = System.currentTimeMillis()
    }

    @Synchronized
    fun setPath(path: String) {
        currentDir = path
        directoryContent.clear()
    }

    @Synchronized
    fun setContent(content: List<FileItem>) {
        directoryContent = ArrayList(content)
        directoryCache[currentDir] = ArrayList(content)
        directoryValidity[currentDir] = System.currentTimeMillis()
    }

    @Synchronized
    fun restoreFromCache(path: String) {
        currentDir = path
        directoryContent = ArrayList(directoryCache[path].orEmpty())
    }

    @Synchronized
    fun clear() {
        currentDir = ""
        directoryContent.clear()
        directoryCache.clear()
        directoryValidity.clear()
    }

    val isDirectoryContentEmpty: Boolean
        @Synchronized get() = directoryContent.isEmpty()

    val currentPath: String
        @Synchronized get() = currentDir

    @Synchronized
    fun getDirectoryContent(): List<FileItem> = ArrayList(directoryContent)

    val isContentValid: Boolean
        @Synchronized get() = isContentValid(currentDir)

    @Synchronized
    fun isContentValid(path: String): Boolean {
        val dirTime = directoryValidity[path] ?: return false
        return (System.currentTimeMillis() - dirTime) < DIR_VALID_TIME
    }

    @Synchronized
    fun isPathInCache(path: String): Boolean = directoryCache.containsKey(path)

    @Synchronized
    fun removePathFromCache(path: String) {
        directoryCache.remove(path)
        directoryValidity.remove(path)
    }

    companion object {
        private const val DIR_VALID_TIME = 300_000L // 5 minutes
    }
}
