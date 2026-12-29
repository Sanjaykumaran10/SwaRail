import { Component, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpClient, HttpErrorResponse, HttpHeaders, HttpParams } from '@angular/common/http';
import { finalize } from 'rxjs';

interface Station { code: string; name: string; city: string }
interface TrainResult {
  number: string; name: string; type: string;
  fromCode: string; fromName: string; toCode: string; toName: string;
  departure: string; arrival: string; serviceDate: string; durationMinutes: number; seatCapacity: number;
}
interface Stop { order: number; code: string; name: string; arrivalMinute: number | null; departureMinute: number | null }
interface Search { from: string; to: string; date: string }
interface AuthResponse { token: string; name: string; email: string; expiresInSeconds: number }
interface Availability { availableSeats: number; capacity: number; serviceDate: string }
interface BookingNotification { eventId: string; pnr: string; type: string; message: string; occurredAt: string; read: boolean }
interface Booking {
  pnr: string; trainNumber: string; trainName: string; fromCode: string; toCode: string;
  departure: string; arrival: string; serviceDate: string; quantity: number;
  status: 'CONFIRMED' | 'WAITLISTED' | 'CANCELLED'; seatNumbers: number[]; cancellable: boolean;
}

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './app.component.html',
  styleUrl: './app.component.css'
})
export class AppComponent implements OnInit {
  private readonly http = inject(HttpClient);
  stations: Station[] = [];
  from = 'SMVB';
  to = 'TUP';
  readonly minDate = this.railDate(0);
  readonly maxDate = this.railDate(90);
  date = this.railDate(1);
  stationsLoading = true;
  searchLoading = false;
  stationError = '';
  searchError = '';
  searchAttempted = false;
  results: TrainResult[] = [];
  activeSearch: Search | null = null;
  sort: 'departure' | 'duration' = 'departure';
  expanded: string | null = null;
  routeLoading = false;
  routeError = '';
  authToken = '';
  accountName = '';
  authMode: 'login' | 'register' | null = null;
  authName = '';
  authEmail = '';
  authPassword = '';
  authBusy = false;
  authError = '';
  bookingTrain: TrainResult | null = null;
  seats: Availability | null = null;
  availabilityBusy = false;
  availabilityError = '';
  quantity = 1;
  allowWaitlist = false;
  bookingBusy = false;
  bookingError = '';
  bookingResult: Booking | null = null;
  private requestId = '';
  showBookings = false;
  showNotifications = false;
  notifications: BookingNotification[] = [];
  notificationsBusy = false;
  notificationError = '';
  readingNotification: string | null = null;
  bookings: Booking[] = [];
  bookingsBusy = false;
  bookingsError = '';
  cancellationPending: string | null = null;
  cancellationBusy = false;
  private readonly timetableCache = new Map<string, Stop[]>();

  ngOnInit(): void { this.loadStations(); }

  loadStations(): void {
    this.stationsLoading = true;
    this.stationError = '';
    this.http.get<Station[]>('/api/stations').pipe(finalize(() => this.stationsLoading = false)).subscribe({
      next: stations => {
        this.stations = stations;
        if (!stations.some(s => s.code === this.from)) this.from = stations[0]?.code ?? '';
        if (!stations.some(s => s.code === this.to)) this.to = stations.find(s => s.code !== this.from)?.code ?? '';
        if (stations.length < 2) this.stationError = 'At least two stations are required.';
      },
      error: () => { this.stationError = 'Could not connect to the train service. Check that the backend is running.'; }
    });
  }

  swap(): void { [this.from, this.to] = [this.to, this.from]; }

  search(): void {
    if (this.stationsLoading || this.searchLoading || this.bookingBusy) return;
    if (!this.from || !this.to || this.from === this.to) {
      this.searchError = 'Choose two different stations.';
      return;
    }
    if (!this.date || this.date < this.minDate || this.date > this.maxDate) {
      this.searchError = 'Choose a date within the next 90 days.';
      return;
    }
    this.bookingTrain = null;
    this.bookingResult = null;
    this.showBookings = false;
    this.searchLoading = true;
    this.searchError = '';
    this.expanded = null;
    this.searchAttempted = true;
    this.results = [];
    this.activeSearch = { from: this.from, to: this.to, date: this.date };
    this.http.get<TrainResult[]>('/api/trains/search', {
      params: new HttpParams().set('from', this.from).set('to', this.to).set('date', this.date)
    }).pipe(finalize(() => this.searchLoading = false)).subscribe({
      next: results => { this.results = results; },
      error: error => { this.searchError = this.errorMessage(error, 'Unable to search trains. Please try again.'); }
    });
  }

  get sortedResults(): TrainResult[] {
    return [...this.results].sort((a, b) => this.sort === 'duration'
      ? a.durationMinutes - b.durationMinutes || a.departure.localeCompare(b.departure)
      : a.departure.localeCompare(b.departure));
  }

  get activeStops(): Stop[] { return this.expanded ? this.timetableCache.get(this.expanded) ?? [] : []; }

  toggleRoute(number: string): void {
    if (this.expanded === number) { this.expanded = null; return; }
    this.expanded = number;
    this.routeError = '';
    this.routeLoading = !this.timetableCache.has(number);
    if (!this.routeLoading) return;
    this.http.get<Stop[]>('/api/trains/' + encodeURIComponent(number) + '/stops').subscribe({
      next: stops => {
        this.timetableCache.set(number, stops);
        if (this.expanded === number) this.routeLoading = false;
      },
      error: error => {
        if (this.expanded === number) {
          this.routeError = this.errorMessage(error, 'Could not load the timetable.');
          this.routeLoading = false;
        }
      }
    });
  }

  openAuth(mode: 'login' | 'register' = 'login'): void {
    this.authMode = mode;
    this.authError = '';
    this.authPassword = '';
    this.scrollTo('account-panel');
  }

  authenticate(): void {
    if (this.authBusy || !this.authMode) return;
    this.authBusy = true;
    this.authError = '';
    const payload = this.authMode === 'register'
      ? { name: this.authName, email: this.authEmail, password: this.authPassword }
      : { email: this.authEmail, password: this.authPassword };
    this.http.post<AuthResponse>('/api/auth/' + this.authMode, payload)
      .pipe(finalize(() => this.authBusy = false)).subscribe({
      next: response => {
        this.authToken = response.token;
        this.accountName = response.name;
        this.authEmail = response.email;
        this.authPassword = '';
        this.authMode = null;
        if (this.bookingTrain) this.scrollTo('booking-' + this.bookingTrain.number);
      },
      error: error => { this.authError = this.errorMessage(error, 'Could not sign in. Check your details and try again.'); }
    });
  }

  logout(): void {
    if (this.bookingBusy || this.cancellationBusy || this.authBusy) return;
    this.authToken = '';
    this.accountName = '';
    this.showNotifications = false;
    this.notifications = [];
    this.notificationError = '';
    this.authPassword = '';
    this.showBookings = false;
    this.bookings = [];
    this.bookingResult = null;
    this.authMode = null;
    this.cancellationPending = null;
  }

  openBooking(train: TrainResult): void {
    if (this.bookingBusy) return;
    if (this.bookingTrain?.number === train.number) { this.bookingTrain = null; return; }
    this.bookingTrain = train;
    this.quantity = 1;
    this.allowWaitlist = false;
    this.bookingResult = null;
    this.bookingError = '';
    this.newRequest();
    this.refreshAvailability();
    this.scrollTo('booking-' + train.number);
  }

  refreshAvailability(): void {
    const train = this.bookingTrain;
    if (!train) return;
    this.seats = null;
    this.availabilityError = '';
    this.availabilityBusy = true;
    this.http.get<Availability>('/api/availability', {params: new HttpParams()
      .set('trainNumber', train.number).set('from', train.fromCode).set('to', train.toCode)
      .set('date', train.departure.slice(0,10))}).subscribe({
      next: seats => { if (this.bookingTrain === train) { this.seats = seats; this.availabilityBusy = false; } },
      error: error => { if (this.bookingTrain === train) { this.availabilityError = this.errorMessage(error, 'Could not check availability.'); this.availabilityBusy = false; } }
    });
  }

  newRequest(): void {
    // Reuse the same key when retrying an identical booking after a lost response.
    this.requestId = crypto.randomUUID();
    this.bookingError = '';
  }

  reserve(): void {
    if (this.bookingBusy || !this.bookingTrain || !this.seats || this.bookingResult) return;
    if (!this.authToken) { this.openAuth(); return; }
    const train = this.bookingTrain;
    const payload = {trainNumber: train.number, from: train.fromCode, to: train.toCode,
      date: train.departure.slice(0,10), quantity: Number(this.quantity),
      allowWaitlist: this.allowWaitlist, requestId: this.requestId};
    this.bookingBusy = true;
    this.bookingError = '';
    this.http.post<Booking>('/api/bookings', payload, this.authOptions())
      .pipe(finalize(() => this.bookingBusy = false)).subscribe({
      next: booking => { this.bookingResult = booking; this.refreshAvailability(); },
      error: error => {
        this.bookingError = this.errorMessage(error, 'Request could not be confirmed. Retry with the same details or check My bookings.');
        if (error instanceof HttpErrorResponse && error.status === 401) {
          this.authToken = ''; this.accountName = ''; this.showNotifications = false; this.notifications = []; this.openAuth();
          this.authError = 'Your session expired. Sign in again to retry.';
        }
        this.refreshAvailability();
      }
    });
  }

  loadBookings(): void {
    if (!this.authToken) { this.openAuth(); return; }
    if (this.bookingsBusy || this.cancellationBusy) return;
    const token = this.authToken;
    this.showBookings = true;
    this.bookingsBusy = true;
    this.bookingsError = '';
    this.cancellationPending = null;
    this.scrollTo('my-bookings');
    this.http.get<Booking[]>('/api/bookings', this.authOptions())
      .pipe(finalize(() => this.bookingsBusy = false)).subscribe({
      next: bookings => { if (this.authToken === token) this.bookings = bookings; },
      error: error => {
        if (this.authToken !== token) return;
        this.bookingsError = this.errorMessage(error, 'Could not load bookings.');
        if (error instanceof HttpErrorResponse && error.status === 401) { this.logout(); this.openAuth(); this.authError = 'Your session expired. Sign in again.'; }
      }
    });
  }

  cancelBooking(pnr: string): void {
    if (this.cancellationBusy || this.cancellationPending !== pnr) return;
    const token = this.authToken;
    this.cancellationBusy = true;
    this.bookingsError = '';
    this.http.post<Booking>('/api/bookings/' + encodeURIComponent(pnr) + '/cancel', {}, this.authOptions())
      .pipe(finalize(() => this.cancellationBusy = false)).subscribe({
      next: booking => {
        this.bookings = this.bookings.map(item => item.pnr === pnr ? booking : item);
        if (this.bookingResult?.pnr === pnr) this.bookingResult = booking;
        this.cancellationPending = null;
        if (this.bookingTrain) this.refreshAvailability();
        // Cancellation may promote another booking belonging to this account.
        this.http.get<Booking[]>('/api/bookings', this.authOptions()).subscribe({
          next: bookings => { if (this.authToken === token) this.bookings = bookings; },
          error: () => {}
        });
      },
      error: error => { this.bookingsError = this.errorMessage(error, 'Cancellation failed. Retry or refresh your bookings.'); }
    });
  }

  loadNotifications(): void {
    if (!this.authToken || this.notificationsBusy || this.readingNotification) return;
    const token = this.authToken;
    this.showNotifications = true;
    this.notificationError = '';
    this.notificationsBusy = true;
    this.scrollTo('notifications-panel');
    this.http.get<BookingNotification[]>('/api/notifications', this.authOptions())
      .pipe(finalize(() => this.notificationsBusy = false)).subscribe({
        next: items => { if (this.authToken === token) this.notifications = items; },
        error: error => { if (this.authToken === token) this.notificationError = this.errorMessage(error, 'Could not load notifications.'); }
      });
  }

  markNotificationRead(eventId: string): void {
    if (!this.authToken || this.readingNotification || this.notificationsBusy) return;
    const token = this.authToken;
    this.readingNotification = eventId;
    this.notificationError = '';
    this.http.post<BookingNotification>('/api/notifications/' + encodeURIComponent(eventId) + '/read', {}, this.authOptions())
      .pipe(finalize(() => this.readingNotification = null)).subscribe({
        next: item => { if (this.authToken === token) this.notifications = this.notifications.map(n => n.eventId === item.eventId ? item : n); },
        error: error => { if (this.authToken === token) this.notificationError = this.errorMessage(error, 'Could not mark notification as read.'); }
      });
  }

  private authOptions(): {headers: HttpHeaders} {
    return {headers: new HttpHeaders({Authorization: 'Bearer ' + this.authToken})};
  }
  private scrollTo(id: string): void {
    requestAnimationFrame(() => document.getElementById(id)?.scrollIntoView({behavior: 'smooth', block: 'nearest'}));
  }

  stationLabel(code: string): string { return this.stations.find(s => s.code === code)?.city ?? code; }
  duration(minutes: number): string { return Math.floor(minutes / 60) + 'h ' + (minutes % 60).toString().padStart(2,'0') + 'm'; }
  dayLabel(value: string): string {
    return new Intl.DateTimeFormat('en-IN', { weekday:'short', month:'short', day:'numeric', timeZone:'UTC' })
      .format(new Date(value.slice(0,10) + 'T00:00:00Z'));
  }
  time(value: string): string { return value.slice(11,16); }
  stopTime(minutes: number | null): string {
    if (minutes === null) return '—';
    return String(Math.floor(minutes / 60) % 24).padStart(2,'0') + ':' + String(minutes % 60).padStart(2,'0')
      + (minutes >= 1440 ? ' +' + Math.floor(minutes / 1440) + 'd' : '');
  }
  private railDate(offset: number): string {
    const parts = new Intl.DateTimeFormat('en-CA', { year:'numeric', month:'2-digit', day:'2-digit', timeZone:'Asia/Kolkata' })
      .formatToParts(new Date());
    const part = (key: string) => parts.find(p => p.type === key)?.value ?? '';
    const day = new Date(part('year') + '-' + part('month') + '-' + part('day') + 'T00:00:00Z');
    day.setUTCDate(day.getUTCDate() + offset);
    return day.toISOString().slice(0,10);
  }
  private errorMessage(error: unknown, fallback: string): string {
    if (error instanceof HttpErrorResponse && typeof error.error?.detail === 'string') return error.error.detail;
    if (error instanceof HttpErrorResponse && error.status === 401) return 'Please sign in again.';
    return fallback;
  }
}
