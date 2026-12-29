import { Component, OnInit, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { finalize } from 'rxjs';

interface Station { code: string; name: string; city: string }
interface TrainResult {
  number: string; name: string; type: string;
  fromCode: string; fromName: string; toCode: string; toName: string;
  departure: string; arrival: string; serviceDate: string; durationMinutes: number; seatCapacity: number;
}
interface Stop { order: number; code: string; name: string; arrivalMinute: number | null; departureMinute: number | null }
interface Search { from: string; to: string; date: string }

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
    if (this.stationsLoading || this.searchLoading) return;
    if (!this.from || !this.to || this.from === this.to) {
      this.searchError = 'Choose two different stations.';
      return;
    }
    if (!this.date || this.date < this.minDate || this.date > this.maxDate) {
      this.searchError = 'Choose a date within the next 90 days.';
      return;
    }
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
    return fallback;
  }
}
