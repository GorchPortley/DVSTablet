#include "track.h"

#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

namespace tt {

Track::~Track() { close(); }

bool Track::open(const std::string& path, unsigned rate) {
    close();

    const int fd = ::open(path.c_str(), O_RDONLY);
    if (fd < 0) return false;

    struct stat st {};
    if (fstat(fd, &st) != 0 || st.st_size < 4) {
        ::close(fd);
        return false;
    }

    // MAP_POPULATE faults the whole mapping in here, on whatever thread
    // loaded the track, instead of leaving it to be faulted lazily from
    // the audio thread. That matters a great deal: the engine renders
    // inline on the USB thread, so a major fault while reading the cache
    // stalls URB turnaround for as long as storage takes to answer -
    // milliseconds - and the measured worst-case engine block is 2.6-3.5 ms
    // against a 726 us budget. MADV_WILLNEED alone is only advisory and
    // guarantees nothing.
    int flags = MAP_SHARED;
#ifdef MAP_POPULATE
    flags |= MAP_POPULATE;
#endif
    void* p = mmap(nullptr, static_cast<size_t>(st.st_size), PROT_READ, flags, fd, 0);
    if (p == MAP_FAILED && (flags & ~MAP_SHARED)) {
        // Some filesystems refuse MAP_POPULATE; a lazy mapping still works.
        p = mmap(nullptr, static_cast<size_t>(st.st_size), PROT_READ, MAP_SHARED, fd, 0);
    }
    if (p == MAP_FAILED) {
        ::close(fd);
        return false;
    }

    // Sequential-ish access with frequent large jumps from scratching;
    // asking for readahead on the whole map keeps needle drops cheap.
    madvise(p, static_cast<size_t>(st.st_size), MADV_WILLNEED);

    // Touch every page so nothing is left to fault in later, even if the
    // kernel ignored MAP_POPULATE. Cheap here, ruinous on the audio thread.
    {
        const volatile char* q = static_cast<const char*>(p);
        const size_t page = 4096;
        volatile char sink = 0;
        for (size_t off = 0; off < static_cast<size_t>(st.st_size); off += page) sink ^= q[off];
        (void)sink;
    }

    fd_ = fd;
    data_ = static_cast<int16_t*>(p);
    mapLen_ = static_cast<size_t>(st.st_size);
    frames_ = static_cast<int64_t>(st.st_size) / 4;  // 2 channels * 2 bytes
    rate_ = rate;
    return true;
}

void Track::close() {
    if (data_) {
        munmap(data_, mapLen_);
        data_ = nullptr;
        mapLen_ = 0;
    }
    if (fd_ >= 0) {
        ::close(fd_);
        fd_ = -1;
    }
    frames_ = 0;
}

}  // namespace tt
